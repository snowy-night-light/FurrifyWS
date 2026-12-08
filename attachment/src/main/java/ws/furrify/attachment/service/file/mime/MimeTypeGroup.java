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

import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A set of mime types matched the way Tika understands them: aliases resolve ("image/jpg" is image/jpeg),
 * parameters are ignored ("audio/wav; codecs=1") and a specialization belongs to the group of its parent
 * (APNG is a PNG). Compare uploads against a group instead of against strings.
 */
public final class MimeTypeGroup {

    private final Set<MediaType> types;

    private MimeTypeGroup(Set<MediaType> types) {
        this.types = types;
    }

    /** A group of these types (names Tika doesn't know are kept as they are). */
    public static MimeTypeGroup of(String... mimeTypes) {
        return new MimeTypeGroup(Arrays.stream(mimeTypes)
                .map(AttachmentMimeTypes::canonical)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet()));
    }

    /** All types of these groups. */
    public static MimeTypeGroup union(MimeTypeGroup... groups) {
        return new MimeTypeGroup(Arrays.stream(groups)
                .flatMap(group -> group.types.stream())
                .collect(Collectors.toUnmodifiableSet()));
    }

    /** This group with more types. */
    public MimeTypeGroup and(String... mimeTypes) {
        return union(this, of(mimeTypes));
    }

    /** {@code mimeType} is one of the group's types or a specialization of one; false for null or garbage. */
    public boolean contains(String mimeType) {
        MediaType type = AttachmentMimeTypes.canonical(mimeType);
        return type != null && types.stream().anyMatch(kind -> AttachmentMimeTypes.REGISTRY.isInstanceOf(type, kind));
    }

    /** The group's types, canonical. */
    public Stream<MediaType> types() {
        return types.stream();
    }

    @Override
    public String toString() {
        return types.toString();
    }
}
