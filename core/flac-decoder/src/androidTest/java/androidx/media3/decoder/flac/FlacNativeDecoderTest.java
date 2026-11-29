package androidx.media3.decoder.flac;

import android.test.InstrumentationTestCase;
import androidx.media3.extractor.FlacStreamMetadata;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;

/** Exercises library loading, JNI callbacks and actual PCM decoding on the device's ABI. */
@SuppressWarnings("deprecation")
public final class FlacNativeDecoderTest extends InstrumentationTestCase {
  public void testNativeDecoderProducesPcm() throws Exception {
    assertTrue("libflacJNI must be packaged for this device", FlacLibrary.isAvailable());
    ByteArrayOutputStream encoded = new ByteArrayOutputStream();
    try (InputStream input = getInstrumentation().getContext().getAssets().open("bear.flac")) {
      byte[] buffer = new byte[8192];
      int count;
      while ((count = input.read(buffer)) != -1) {
        encoded.write(buffer, 0, count);
      }
    }

    FlacDecoderJni decoder = new FlacDecoderJni();
    try {
      decoder.setData(ByteBuffer.wrap(encoded.toByteArray()));
      FlacStreamMetadata metadata = decoder.decodeStreamMetadata();
      assertEquals(48000, metadata.sampleRate);
      assertEquals(2, metadata.channels);
      assertEquals(16, metadata.bitsPerSample);
      assertEquals(131568, metadata.totalSamples);
      ByteBuffer pcm = ByteBuffer.allocateDirect(metadata.getMaxDecodedFrameSize());
      long decodedBytes = 0;
      boolean nonSilent = false;
      for (int frame = 0; frame < 128; frame++) {
        decoder.decodeSample(pcm);
        if (!pcm.hasRemaining()) {
          break;
        }
        decodedBytes += pcm.remaining();
        while (pcm.hasRemaining()) {
          nonSilent |= pcm.get() != 0;
        }
      }
      assertEquals(metadata.totalSamples * metadata.channels * 2, decodedBytes);
      assertTrue("Decoded PCM must contain audible samples", nonSilent);
    } finally {
      decoder.release();
    }
  }
}
