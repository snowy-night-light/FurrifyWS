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
package ws.furrify.attachment.service.file.mime;

import org.apache.tika.mime.MediaType;
import org.apache.tika.mime.MediaTypeRegistry;
import org.apache.tika.mime.MimeTypes;

import java.util.Locale;

/**
 * Mime types the attachment service handles, and groups of them. Types detected by Tika are compared through
 * {@link MimeTypeGroup}s (aliases and specializations included), never with {@code equals}/{@code startsWith}
 * on strings. The string constants are the names stored with a file and sent as Content-Type.
 */
public final class AttachmentMimeTypes {

    /** Tika's type registry: aliases ("image/jpg") and specializations (APNG is a PNG) resolve through it. */
    static final MediaTypeRegistry REGISTRY = MimeTypes.getDefaultMimeTypes().getMediaTypeRegistry();

    // --- images ---
    public static final String IMAGE_JPEG = "image/jpeg";
    public static final String IMAGE_PNG = "image/png";
    public static final String IMAGE_APNG = "image/apng";
    public static final String IMAGE_GIF = "image/gif";
    public static final String IMAGE_WEBP = "image/webp";
    public static final String IMAGE_JXL = "image/jxl";
    public static final String IMAGE_AVIF = "image/avif";
    public static final String IMAGE_HEIC = "image/heic";
    public static final String IMAGE_HEIF = "image/heif";
    public static final String IMAGE_TIFF = "image/tiff";
    public static final String IMAGE_BMP = "image/bmp";
    public static final String IMAGE_SVG = "image/svg+xml";

    // --- audio ---
    /** WAV as Tika names it. */
    public static final String AUDIO_WAV = "audio/vnd.wave";
    public static final String AUDIO_FLAC = "audio/flac";

    // --- video ---
    public static final String VIDEO_MP4 = "video/mp4";
    public static final String VIDEO_WEBM = "video/webm";
    public static final String VIDEO_MATROSKA = "video/x-matroska";
    public static final String VIDEO_QUICKTIME = "video/quicktime";
    public static final String VIDEO_AVI = "video/x-msvideo";
    public static final String VIDEO_FLV = "video/x-flv";
    public static final String VIDEO_MPEG = "video/mpeg";
    public static final String VIDEO_OGG = "video/ogg";

    // --- other ---
    public static final String APPLICATION_SWF = "application/x-shockwave-flash";
    public static final String APPLICATION_OCTET_STREAM = "application/octet-stream";

    // --- groups (every name a format goes by) ---
    public static final MimeTypeGroup JPEG = MimeTypeGroup.of(IMAGE_JPEG, "image/pjpeg", "image/jpg");
    /** PNG, APNG included (it is often typed image/png). */
    public static final MimeTypeGroup PNG = MimeTypeGroup.of(IMAGE_PNG, IMAGE_APNG, "image/vnd.mozilla.apng");
    public static final MimeTypeGroup GIF = MimeTypeGroup.of(IMAGE_GIF);
    public static final MimeTypeGroup WEBP = MimeTypeGroup.of(IMAGE_WEBP);
    public static final MimeTypeGroup JXL = MimeTypeGroup.of(IMAGE_JXL);
    /** HEIF containers: HEIC, AVIF and their image sequences. */
    public static final MimeTypeGroup HEIF = MimeTypeGroup.of(IMAGE_HEIC, IMAGE_HEIF,
            "image/heic-sequence", "image/heif-sequence", IMAGE_AVIF, "image/avif-sequence");
    public static final MimeTypeGroup SVG = MimeTypeGroup.of(IMAGE_SVG, "image/svg");
    /** Images that can hold an animation (whether a given file does is up to its content). */
    public static final MimeTypeGroup ANIMATABLE_IMAGE = MimeTypeGroup.union(GIF, PNG, WEBP, JXL, HEIF);

    public static final MimeTypeGroup WAV = MimeTypeGroup.of(AUDIO_WAV, "audio/wav", "audio/wave", "audio/x-wav");
    public static final MimeTypeGroup FLAC = MimeTypeGroup.of(AUDIO_FLAC, "audio/x-flac");

    public static final MimeTypeGroup SWF = MimeTypeGroup.of(APPLICATION_SWF);

    private AttachmentMimeTypes() {
    }

    /** Tika's canonical form of a type (alias resolved, parameters dropped, lower case); null when it isn't one. */
    public static MediaType canonical(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) return null;
        MediaType type = MediaType.parse(mimeType.trim().toLowerCase(Locale.ROOT));
        return type == null ? null : REGISTRY.normalize(type.getBaseType());
    }

    /** The top-level kind of {@code mimeType}; {@link MimeCategory#OTHER} when it isn't a valid type. */
    public static MimeCategory category(String mimeType) {
        MediaType type = canonical(mimeType);
        if (type == null) return MimeCategory.OTHER;
        return switch (type.getType()) {
            case "image" -> MimeCategory.IMAGE;
            case "audio" -> MimeCategory.AUDIO;
            case "video" -> MimeCategory.VIDEO;
            case "text" -> MimeCategory.TEXT;
            case "application" -> MimeCategory.APPLICATION;
            default -> MimeCategory.OTHER;
        };
    }
}
