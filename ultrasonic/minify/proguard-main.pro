-dontobfuscate

### Don't remove subsonic api serializers/entities
-keep class org.moire.ultrasonic.api.subsonic.** { *; }

## Jackson reads the Octo contract and durable wave snapshots by reflection.
-keep class org.moire.ultrasonic.api.octo.** { *; }
-keep class org.moire.ultrasonic.service.SavedWave { *; }
-keep class org.moire.ultrasonic.service.PendingWaveFeedback { *; }

## Media3 loads its FLAC extension by reflection; JNI depends on these names.
-keep class androidx.media3.decoder.flac.** { *; }
-keep class androidx.media3.extractor.FlacStreamMetadata { *; }
-keep class androidx.media3.extractor.metadata.flac.PictureFrame { *; }

## Don't remove the domain models
-keep class org.moire.ultrasonic.domain.** { *; }

## Don't remove the imageloader
-keep class org.moire.ultrasonic.imageloader.** { *; }
-keep class org.moire.ultrasonic.provider.AlbumArtContentProvider { *; }

## Don't remove NowPlayingFragment
-keep class org.moire.ultrasonic.fragment.NowPlayingFragment { *; }

# Durable playlist snapshots use Java serialization.
-keep class org.moire.ultrasonic.service.LocalPlaylists { *; }
