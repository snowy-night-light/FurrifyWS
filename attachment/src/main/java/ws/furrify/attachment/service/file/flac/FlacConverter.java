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

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import ws.furrify.attachment.service.file.mime.AttachmentMimeTypes;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Lossless FLAC conversion of WAV uploads with the reference encoder ({@code flac}), checked with
 * ffmpeg/ffprobe; exiftool reads the metadata kept in the database when it can't all go into the FLAC.
 * <p>
 * FLAC holds integer samples only (8 to 32 bits): WAVs with floating-point samples, and WAVs holding a
 * compressed codec (ADPCM, MP3, ...), are kept as they are.
 * <p>
 * First the WAV's other chunks (LIST/INFO, bext, iXML, cue points, ID3, ...) are stored in the FLAC as
 * they are ({@code --keep-foreign-metadata}); that FLAC is used when it rebuilds the WAV byte for byte.
 * Otherwise the samples alone are encoded and must decode to the same samples as the WAV; the caller
 * then keeps the WAV's metadata in the database. Its tags (title, artist, ...) are written as Vorbis
 * comments either way, so players show them. A conversion that fails or doesn't verify returns empty:
 * the caller keeps the original.
 */
@Slf4j
@Component
public class FlacConverter {

    public static final String FLAC_EXTENSION = "flac";

    /** ffprobe codecs of integer PCM in a WAV: FLAC holds these losslessly. */
    private static final Set<String> INTEGER_PCM = Set.of("pcm_u8", "pcm_s16le", "pcm_s24le", "pcm_s32le");
    /** ffprobe codecs of floating-point PCM: FLAC has no floating-point samples. */
    private static final Set<String> FLOAT_PCM = Set.of("pcm_f32le", "pcm_f64le", "pcm_f16le", "pcm_f24le");

    /** ffmpeg's tag names whose usual Vorbis comment name differs from the upper-cased name. */
    private static final Map<String, String> VORBIS_NAMES = Map.of(
            "track", "TRACKNUMBER",
            "disc", "DISCNUMBER",
            "album_artist", "ALBUMARTIST");
    /** Field names a Vorbis comment allows (printable ASCII without '='), kept to the usual ones. */
    private static final Pattern VORBIS_NAME = Pattern.compile("[A-Z0-9_ ~.-]{1,64}");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** Compression level of the flac encoder, 0 (fastest) to 8 (smallest). Always lossless. */
    @Value("${furrify.flac.compression-level:8}")
    private int compressionLevel;
    /** Conversions running at once (0 = half the CPU threads); the rest wait their turn. */
    @Value("${furrify.flac.max-concurrent:0}")
    private int maxConcurrent;
    @Value("${furrify.flac.timeout-seconds:600}")
    private long timeoutSeconds;
    @Value("${furrify.flac.flac:flac}")
    private String flac;
    @Value("${furrify.flac.ffmpeg:ffmpeg}")
    private String ffmpeg;
    @Value("${furrify.flac.ffprobe:ffprobe}")
    private String ffprobe;
    @Value("${furrify.flac.exiftool:exiftool}")
    private String exiftool;

    private volatile Semaphore conversionSlots;

    /**
     * A verified FLAC of a WAV; delete {@link #flacFile} when done with it. {@code wavReconstructible}: the
     * FLAC holds all of the WAV (its chunks included) and rebuilds it byte for byte, so no metadata is lost.
     */
    public record Conversion(File flacFile, boolean wavReconstructible) {
    }

    /** Whether files of this type are tried (WAV); whether one converts depends on its samples. */
    public static boolean isConvertible(String mimeType) {
        return AttachmentMimeTypes.WAV.contains(mimeType);
    }

    /**
     * Convert the WAV {@code source} losslessly; empty when it can't be done (floating-point or compressed
     * samples, a WAV the encoder rejects) or doesn't verify. Only {@code furrify.flac.max-concurrent} run at once.
     */
    public Optional<Conversion> convert(File source, String mimeType) {
        if (!isConvertible(mimeType)) return Optional.empty();
        Semaphore slots = conversionSlots();
        try {
            slots.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        try {
            return convertNow(source);
        } finally {
            slots.release();
        }
    }

    private Semaphore conversionSlots() {
        Semaphore slots = conversionSlots;
        if (slots == null) {
            synchronized (this) {
                if (conversionSlots == null) {
                    // flac encodes on one thread
                    int concurrent = maxConcurrent > 0 ? maxConcurrent : Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
                    conversionSlots = new Semaphore(concurrent, true);
                    log.info("FLAC: up to {} conversions at once, compression level {}", concurrent, level());
                }
                slots = conversionSlots;
            }
        }
        return slots;
    }

    /** The configured compression level, kept within what flac accepts. */
    private int level() {
        return Math.clamp(compressionLevel, 0, 8);
    }

    private Optional<Conversion> convertNow(File source) {
        Path work = null;
        try {
            String codec = audioStream(source.toPath()).codec();
            if (FLOAT_PCM.contains(codec)) {
                log.debug("{} has floating-point samples ({}), FLAC holds integer samples only: kept as WAV", source.getName(), codec);
                return Optional.empty();
            }
            if (!INTEGER_PCM.contains(codec)) {
                log.debug("{} holds {}, not integer PCM: kept as WAV", source.getName(), codec);
                return Optional.empty();
            }
            work = Files.createTempDirectory("flac-");
            Path out = work.resolve("out.flac");
            List<String> tags = vorbisComments(source.toPath());

            // everything: the WAV's other chunks go into the FLAC as they are, used when the WAV rebuilds from it
            try {
                encode(source.toPath(), out, tags, true);
                Path rebuilt = work.resolve("rebuilt.wav");
                run(flac, "--silent", "-f", "-d", "--keep-foreign-metadata", "-o", rebuilt.toString(), out.toString());
                if (Files.mismatch(source.toPath(), rebuilt) == -1) {
                    return Optional.of(new Conversion(moveOut(out), true));
                }
                log.debug("FLAC of {} with its chunks doesn't rebuild the WAV byte for byte, encoding the samples only", source.getName());
            } catch (IOException e) {
                log.debug("FLAC of {} with its chunks failed, encoding the samples only: {}", source.getName(), e.getMessage());
            }

            // the samples (and tags) only: the caller keeps the WAV's metadata
            Files.deleteIfExists(out);
            encode(source.toPath(), out, tags, false);
            if (!sameSamples(source.toPath(), out)) {
                log.warn("FLAC of {} does not decode to the same samples, keeping the original", source.getName());
                return Optional.empty();
            }
            return Optional.of(new Conversion(moveOut(out), false));
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.warn("FLAC conversion of {} failed, keeping the original: {}", source.getName(), e.getMessage());
            return Optional.empty();
        } finally {
            deleteQuietly(work);
        }
    }

    private void encode(Path wav, Path out, List<String> tags, boolean keepChunks) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(flac, "--silent", "-f", "--verify", "-" + level()));
        if (keepChunks) command.add("--keep-foreign-metadata");
        for (String tag : tags) {
            command.add("-T");
            command.add(tag);
        }
        command.addAll(List.of("-o", out.toString(), wav.toString()));
        run(command.toArray(String[]::new));
    }

    /** First audio stream as ffprobe reads it. */
    private record AudioStream(String codec, String sampleRate, String channels) {
    }

    private AudioStream audioStream(Path file) throws IOException, InterruptedException {
        String probe = run(ffprobe, "-v", "error", "-select_streams", "a:0",
                "-show_entries", "stream=codec_name,sample_rate,channels", "-of", "csv=p=0", file.toString()).trim();
        String[] cols = probe.split(",");
        if (cols.length < 3) throw new IOException("no audio stream found (" + probe + ")");
        return new AudioStream(cols[0].trim(), cols[1].trim(), cols[2].trim());
    }

    /**
     * Same sample rate, channels and samples: both decoded by ffmpeg to 32-bit integers (lossless for every
     * integer depth, 8 to 32 bits, and the same scaling for both) and hashed.
     */
    private boolean sameSamples(Path wav, Path flacFile) throws IOException, InterruptedException {
        AudioStream a = audioStream(wav);
        AudioStream b = audioStream(flacFile);
        if (!a.sampleRate().equals(b.sampleRate()) || !a.channels().equals(b.channels())) return false;
        return sampleHash(wav).equals(sampleHash(flacFile));
    }

    private String sampleHash(Path file) throws IOException, InterruptedException {
        String md5 = run(ffmpeg, "-v", "error", "-i", file.toString(), "-map", "0:a:0", "-c:a", "pcm_s32le", "-f", "md5", "-").trim();
        if (!md5.startsWith("MD5=")) throw new IOException("ffmpeg gave no sample hash for " + file.getFileName());
        return md5;
    }

    /**
     * The WAV's tags (LIST/INFO, bext, ID3 as ffmpeg reads them) as Vorbis comments ({@code NAME=value}).
     * Empty when there are none or ffprobe can't read them: tags never stop a conversion.
     */
    List<String> vorbisComments(Path wav) {
        try {
            String json = run(ffprobe, "-v", "error", "-show_entries", "format_tags", "-of", "json", wav.toString());
            Map<String, Object> probe = JSON.readValue(json, new TypeReference<>() {
            });
            if (!(probe.get("format") instanceof Map<?, ?> format) || !(format.get("tags") instanceof Map<?, ?> tags)) {
                return List.of();
            }
            List<String> comments = new ArrayList<>();
            for (var entry : tags.entrySet()) {
                String key = String.valueOf(entry.getKey()).toLowerCase(Locale.ROOT);
                String name = VORBIS_NAMES.getOrDefault(key, key.toUpperCase(Locale.ROOT));
                String value = String.valueOf(entry.getValue());
                if (VORBIS_NAME.matcher(name).matches() && !value.isBlank()) {
                    comments.add(name + "=" + value);
                }
            }
            return comments;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.debug("Tags of {} could not be read: {}", wav.getFileName(), e.getMessage());
            return List.of();
        }
    }

    /**
     * exiftool keys (-G1) that describe how a WAV is encoded rather than its content: file facts and derived
     * values, and the format chunk (codec, channels, rate, bit depth). All of that is in the FLAC.
     */
    private static final Pattern ENCODING_DETAILS = Pattern.compile("^("
            + "Composite:.*"
            // file facts, but not a comment
            + "|File:(?!Comment$).*"
            + "|RIFF:(Encoding|NumChannels|SampleRate|AvgBytesPerSec|BitsPerSample|ValidBitsPerSample|ChannelMask"
            + "|SubFormat|NumberOfSamples|BlockAlign)"
            + ")$");

    /**
     * The WAV's metadata to keep in the database for a FLAC that doesn't hold its chunks as they are
     * ({@link Conversion#wavReconstructible()} false): everything exiftool reads (INFO, bext, iXML, ID3, cue
     * points, ...) except encoding details. Keyed {@code Group:Tag}, binary values base64; empty when nothing
     * is left or exiftool can't read the file. A FLAC that rebuilds the WAV loses nothing: never call it then.
     */
    public Optional<Map<String, Object>> metadataLostInConversion(File wav) {
        try {
            String json = run(exiftool, "-json", "-a", "-G1", "-b", "--System:all", "--ExifTool:all", "--File:FileName", wav.getAbsolutePath());
            List<Map<String, Object>> entries = JSON.readValue(json, new TypeReference<>() {
            });
            if (entries.isEmpty()) return Optional.empty();
            Map<String, Object> metadata = new LinkedHashMap<>(entries.getFirst());
            metadata.remove("SourceFile");
            metadata.keySet().removeIf(key -> ENCODING_DETAILS.matcher(key).matches());
            return metadata.isEmpty() ? Optional.empty() : Optional.of(metadata);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.debug("Metadata of {} could not be read: {}", wav.getName(), e.getMessage());
            return Optional.empty();
        }
    }

    /** Run a tool; its stdout is returned, a non-zero exit or timeout is an IOException with its stderr. */
    private String run(String... command) throws IOException, InterruptedException {
        Path stdout = Files.createTempFile("flac-out-", ".txt");
        Path stderr = Files.createTempFile("flac-err-", ".txt");
        try {
            Process process = new ProcessBuilder(command)
                    .redirectOutput(stdout.toFile())
                    .redirectError(stderr.toFile())
                    .start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException(command[0] + " timed out after " + timeoutSeconds + "s");
            }
            if (process.exitValue() != 0) {
                String err = Files.readString(stderr, StandardCharsets.UTF_8).trim();
                throw new IOException(command[0] + " exited with " + process.exitValue() + (err.isEmpty() ? "" : ": " + abbreviate(err)));
            }
            return Files.readString(stdout, StandardCharsets.UTF_8);
        } finally {
            Files.deleteIfExists(stdout);
            Files.deleteIfExists(stderr);
        }
    }

    private static File moveOut(Path flacFile) throws IOException {
        Path target = Files.createTempFile("converted-", "." + FLAC_EXTENSION);
        Files.move(flacFile, target, StandardCopyOption.REPLACE_EXISTING);
        return target.toFile();
    }

    private static String abbreviate(String s) {
        return s.length() > 500 ? s.substring(0, 500) + "…" : s;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) return;
        try (var files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
        }
    }
}
