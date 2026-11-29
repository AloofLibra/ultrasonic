"""Disposable authenticated API22 playback fixture. No production data is read or written.

Run: python tools/mock_octosonic.py --port 8765
Android emulator server: http://10.0.2.2:8765, user test, password test.
Requires ffmpeg on PATH only to generate MP3/FLAC fixtures; standard library otherwise.
"""
import argparse
import array
import base64
import hashlib
import json
import math
import shutil
import struct
import subprocess
import wave
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parents[1] / "artifacts" / "mock"
STARS = {"song-1"}
SESSIONS = {}
DOWNLOAD_RETRIED = set()


def song(index):
    suffix = ("flac", "mp3", "wav")[(index - 1) % 3]
    value = dict(id=f"song-{index}", parent="album-1", isDir=False,
                 title=f"Night Drive {index:04d}", artist=f"MyWave Artist {index % 11 + 1}",
                 album="Roadside Sessions", albumId="album-1", artistId="artist-1",
                 coverArt="art-1", duration=20, suffix=suffix, bitRate=128,
                 contentType={"flac": "audio/flac", "mp3": "audio/mpeg", "wav": "audio/wav"}[suffix],
                 track=index, year=2026, genre="Electronic", source="library")
    if value["id"] in STARS:
        value["starred"] = "2026-10-14T00:00:00"
    return value


def fixtures():
    ROOT.mkdir(parents=True, exist_ok=True)
    wav_file = ROOT / "tone.wav"
    if not wav_file.exists():
        samples = array.array("h", (int(1200 * math.sin(2 * math.pi * 220 * i / 24000))
                                    for i in range(20 * 24000)))
        with wave.open(str(wav_file), "wb") as output:
            output.setparams((1, 2, 24000, 0, "NONE", "not compressed"))
            output.writeframes(samples.tobytes())
    for suffix in ("mp3", "flac"):
        target = ROOT / f"tone.{suffix}"
        if not target.exists():
            subprocess.run([shutil.which("ffmpeg") or "ffmpeg", "-hide_banner", "-loglevel", "error",
                            "-y", "-i", str(wav_file), str(target)], check=True)
    if not (ROOT / "cover.png").exists():
        size = 256
        pixels = b"".join(b"\0" + bytes((60 + y // 4, 35, 95 + y // 3)) * size
                          for y in range(size))
        def chunk(kind, data):
            return struct.pack(">I", len(data)) + kind + data + struct.pack(
                ">I", zlib.crc32(kind + data))
        (ROOT / "cover.png").write_bytes(b"\x89PNG\r\n\x1a\n" +
            chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b""))


def authorized(query, header):
    if header == "Basic " + base64.b64encode(b"test:test").decode():
        return True
    if query.get("u", [""])[0] != "test":
        return False
    password = query.get("p", [""])[0]
    token = query.get("t", [""])[0]
    salt = query.get("s", [""])[0]
    return password in ("test", "enc:74657374") or (
        bool(salt) and token == hashlib.md5(("test" + salt).encode()).hexdigest())


def batch(session, cursor):
    start = int(cursor)
    return dict(sessionId=session, cursor=str(start + 20), hasMore=True, relaxed=False,
                items=[song(i) for i in range(start + 1, start + 21)])


class Handler(BaseHTTPRequestHandler):
    def log_message(self, format, *args):
        pass

    def json(self, value, status=200):
        data = json.dumps(value).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def file(self, path, content_type):
        data = path.read_bytes()
        start, end = 0, len(data) - 1
        ranged = self.headers.get("Range", "")
        if ranged.startswith("bytes="):
            bounds = ranged[6:].split("-", 1)
            start = int(bounds[0] or 0)
            end = min(int(bounds[1]) if bounds[1] else end, end)
        if start > end:
            self.send_error(416)
            return
        self.send_response(206 if ranged else 200)
        self.send_header("Content-Type", content_type)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        if ranged:
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(data)}")
        self.end_headers()
        self.wfile.write(data[start:end + 1])

    def do_GET(self):
        parsed = urlsplit(self.path)
        query = parse_qs(parsed.query)
        if not authorized(query, self.headers.get("Authorization")):
            self.json({"error": "Test credentials required"}, 401)
            return
        path = parsed.path
        if path == "/api/capabilities":
            self.json(dict(myWave=True, libraryUploads=False, version=1))
            return
        if path.startswith("/api/radio/sessions/"):
            session = path.split("/")[4]
            self.json(batch(session, query.get("cursor", ["0"])[0]))
            return
        operation = path.rsplit("/", 1)[-1].removesuffix(".view")
        identifier = query.get("id", ["song-1"])[0]
        if operation in ("stream", "download"):
            if operation == "stream" and identifier == "song-402" and identifier not in DOWNLOAD_RETRIED:
                DOWNLOAD_RETRIED.add(identifier)
                data = (ROOT / "tone.wav").read_bytes()
                self.send_response(200)
                self.send_header("Content-Type", "audio/wav")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data[:16000])
                self.close_connection = True
                return
            if operation == "download" and identifier == "song-403":
                self.json({"subsonic-response": dict(status="ok", version="1.16.1")})
                return
            if operation == "download" and identifier == "song-402" and identifier not in DOWNLOAD_RETRIED:
                DOWNLOAD_RETRIED.add(identifier)
                self.json({"error": "Temporary fixture failure"}, 503)
                return
            track = song(int(identifier.split("-")[-1]))
            self.file(ROOT / ("tone." + track["suffix"]), track["contentType"])
            with (ROOT / "events.jsonl").open("a") as output:
                output.write(json.dumps(dict(event="stream", songId=identifier,
                                             format=track["suffix"], operation=operation,
                                             range=self.headers.get("Range"))) + "\n")
            return
        if operation == "getCoverArt":
            self.file(ROOT / "cover.png", "image/png")
            return
        response = dict(status="ok", version="1.16.1", type="octo", serverVersion="mock",
                        openSubsonic=True)
        tracks = [song(i) for i in range(1, 31)]
        album = dict(id="album-1", parent="artist-1", isDir=True, title="Roadside Sessions",
                     name="Roadside Sessions", artist="MyWave Artists", coverArt="art-1",
                     songCount=30, duration=600, song=tracks)
        artist = dict(id="artist-1", name="MyWave Artists", albumCount=1, album=[album])
        playlist = dict(id="playlist-1", name="Night Drive", songCount=30, duration=600,
                        owner="test", public=False, coverArt="art-1", entry=tracks)
        if operation == "getLicense":
            response["license"] = dict(valid=True)
        elif operation == "getUser":
            response["user"] = dict(username="test", streamRole=True, downloadRole=True,
                                    playlistRole=True, scrobblingEnabled=True)
        elif operation == "getMusicFolders":
            response["musicFolders"] = dict(musicFolder=[dict(id=1, name="MyWave")])
        elif operation in ("getArtists", "getIndexes"):
            response["artists" if operation == "getArtists" else "indexes"] = dict(
                index=[dict(name="M", artist=[artist])], child=[])
        elif operation == "getArtist":
            response["artist"] = artist
        elif operation in ("getAlbumList", "getAlbumList2"):
            response["albumList2" if operation.endswith("2") else "albumList"] = dict(album=[album])
        elif operation == "getAlbum":
            response["album"] = album
        elif operation == "getMusicDirectory":
            response["directory"] = dict(id=identifier, name=album["name"], child=tracks)
        elif operation == "getPlaylists":
            response["playlists"] = dict(playlist=[playlist])
        elif operation == "getPlaylist":
            response["playlist"] = playlist
        elif operation in ("getStarred", "getStarred2"):
            response["starred2" if operation.endswith("2") else "starred"] = dict(
                song=[track for track in tracks if track["id"] in STARS], album=[], artist=[])
        elif operation == "star":
            STARS.update(query.get("id", []))
        elif operation == "unstar":
            STARS.difference_update(query.get("id", []))
        elif operation in ("getRandomSongs", "getSimilarSongs2"):
            response["similarSongs2" if operation.endswith("2") else "randomSongs"] = dict(song=tracks)
        elif operation in ("search2", "search3"):
            if query.get("query") == ["040"]:
                tracks = [song(i) for i in (401, 402, 403)]
            response[operation.replace("search", "searchResult")] = dict(
                song=[track for track in tracks if query.get("query", [""])[0].lower()
                      in (track["title"] + track["artist"]).lower()], album=[album], artist=[artist])
        elif operation == "getSong":
            response["song"] = song(int(identifier.split("-")[-1]))
        self.json({"subsonic-response": response})

    def do_POST(self):
        query = parse_qs(urlsplit(self.path).query)
        if not authorized(query, self.headers.get("Authorization")):
            self.json({"error": "Test credentials required"}, 401)
            return
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", "0"))) or b"{}")
        path = urlsplit(self.path).path
        if path == "/api/radio/sessions":
            session = f"mock-{len(SESSIONS) + 1}"
            SESSIONS[session] = body
            self.json(batch(session, "0"), 201)
        elif path.endswith("/feedback"):
            with (ROOT / "events.jsonl").open("a") as output:
                output.write(json.dumps(dict(event="feedback", **body)) + "\n")
            self.json({"accepted": True})
        else:
            self.json({})

    def do_DELETE(self):
        self.json({})


def self_check():
    assert authorized({"u": ["test"], "p": ["enc:74657374"]}, None)
    assert not authorized({"u": ["test"], "p": ["wrong"]}, None)
    assert batch("check", "20")["items"][0]["id"] == "song-21"
    assert len({item["id"] for item in batch("check", "0")["items"]}) == 20
    assert {song(i)["suffix"] for i in (1, 2, 3)} == {"mp3", "flac", "wav"}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--self-check", action="store_true")
    options = parser.parse_args()
    self_check()
    if options.self_check:
        print("Mock self-check passed")
    else:
        fixtures()
        print(f"Disposable mock on http://127.0.0.1:{options.port}", flush=True)
        ThreadingHTTPServer(("127.0.0.1", options.port), Handler).serve_forever()
