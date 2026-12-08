/*
 * furrify-attachment-service - Furrify Workspace Project
 * Copyright © 2026 FurrifyWS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package ws.furrify.attachment.service.file.flac;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class FlacConverterTest {

    @Test
    void convertibleTypes() {
        assertTrue(FlacConverter.isConvertible("audio/vnd.wave"));
        assertTrue(FlacConverter.isConvertible("audio/wav"));
        assertTrue(FlacConverter.isConvertible("audio/x-wav"));
        assertTrue(FlacConverter.isConvertible("audio/vnd.wave; codec=1"), "parameters don't matter");
        assertFalse(FlacConverter.isConvertible("audio/flac"));
        assertFalse(FlacConverter.isConvertible("audio/mpeg"));
        assertFalse(FlacConverter.isConvertible("image/png"));
        assertFalse(FlacConverter.isConvertible(null));
    }

    @Test
    void integerWavsRebuildByteForByte(@TempDir Path dir) throws Exception {
        assumeTrue(onPath("flac") && onPath("ffmpeg") && onPath("ffprobe"), "tools not installed");
        FlacConverter converter = toolConverter();
        for (String codec : new String[]{"pcm_u8", "pcm_s16le", "pcm_s24le", "pcm_s32le"}) {
            Path wav = wav(dir, codec);
            var conversion = converter.convert(wav.toFile(), "audio/vnd.wave");
            assertTrue(conversion.isPresent(), codec + " converts");
            assertTrue(conversion.get().wavReconstructible(), codec + ": the WAV, its INFO chunk included, rebuilds from the FLAC");
            String flac = new String(Files.readAllBytes(conversion.get().flacFile().toPath()), StandardCharsets.ISO_8859_1);
            assertTrue(flac.contains("TITLE=Test tone"), codec + ": the INFO title is a Vorbis comment too");
            conversion.get().flacFile().delete();
        }
    }

    @Test
    void floatingPointWavIsKept(@TempDir Path dir) throws Exception {
        assumeTrue(onPath("flac") && onPath("ffmpeg") && onPath("ffprobe"), "tools not installed");
        FlacConverter converter = toolConverter();
        assertTrue(converter.convert(wav(dir, "pcm_f32le").toFile(), "audio/vnd.wave").isEmpty(), "FLAC holds no floating-point samples");
        assertTrue(converter.convert(wav(dir, "pcm_f64le").toFile(), "audio/vnd.wave").isEmpty(), "FLAC holds no floating-point samples");
    }

    /** A second of a stereo tone with an INFO title, in this ffmpeg codec. */
    private static Path wav(Path dir, String codec) throws Exception {
        Path wav = dir.resolve(codec + ".wav");
        Process process = new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=f=440:d=1", "-ac", "2",
                "-metadata", "title=Test tone", "-c:a", codec, wav.toString()).inheritIO().start();
        assertEquals(0, process.waitFor());
        return wav;
    }

    private static FlacConverter toolConverter() {
        FlacConverter converter = new FlacConverter();
        ReflectionTestUtils.setField(converter, "compressionLevel", 5);
        ReflectionTestUtils.setField(converter, "timeoutSeconds", 120L);
        for (String f : new String[]{"flac", "ffmpeg", "ffprobe", "exiftool"}) ReflectionTestUtils.setField(converter, f, f);
        return converter;
    }

    private static boolean onPath(String tool) {
        for (String dir : System.getenv().getOrDefault("PATH", "").split(File.pathSeparator)) {
            if (new File(dir, tool).canExecute()) return true;
        }
        return false;
    }
}
