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
package ws.furrify.attachment.service.file.storage;

import com.google.common.io.Files;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.FileSystemUtils;
import ws.furrify.attachment.exception.AttachmentErrors;
import ws.furrify.attachment.service.file.jxl.JxlConverter;
import ws.furrify.attachment.service.file.mime.AttachmentMimeTypes;
import ws.furrify.attachment.service.file.storage.thumbnail.ThumbnailGenerator;
import ws.furrify.attachment.service.file.storage.vo.UploadedFileReference;
import ws.furrify.core.exception.ServiceLogicException;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.UUID;

import static java.nio.file.Files.createDirectories;
import static java.nio.file.Files.createLink;

@Slf4j
public class HostMountpointV1FileMassStorageStrategy implements FileMassStorageStrategy {

    private final String MOUNT_POINT_PATH = "/furrify/data";

    private final ThumbnailGenerator thumbnailGenerator = new ThumbnailGenerator();
    private final JxlConverter jxlConverter;

    public HostMountpointV1FileMassStorageStrategy(JxlConverter jxlConverter) {
        this.jxlConverter = jxlConverter;
    }

    @Override
    public UploadedFileReference uploadFile(UUID id, String mimeType, File file, boolean replaceExisting) {
        return uploadFile(id, file, file, mimeType, replaceExisting);
    }

    @Override
    public UploadedFileReference uploadFile(UUID id, File file, File thumbnailSource, String thumbnailSourceMimeType, boolean replaceExisting) {
        try {
            Path destinationFilePath = getDestinationFilePath(id, file);

            // Ensure parent directory exists
            createDirectories(destinationFilePath.getParent());

            URI destinationThumbnailUri = storeThumbnail(id, thumbnailSource, thumbnailSourceMimeType);

            // Main file
            Files.move(file, destinationFilePath.toFile());

            String ext = Files.getFileExtension(file.getName());
            return UploadedFileReference.of(URI.create("/" + id + "/attachment" + (ext.isEmpty() ? "" : "." + ext)), destinationThumbnailUri, getStorageServiceId());
        } catch (IOException e) {
            log.error("Failed to process attachment file.", e);

            throw new ServiceLogicException(AttachmentErrors.FILE_PROCESSING_FAILURE.getErrorMessage(file.getName()));
        }
    }

    /**
     * Thumbnail (JPEG from the generator) stored as {@code thumbnail.jxl}, transcoded losslessly so
     * the JPEG can be rebuilt as its fallback; as {@code thumbnail.jpg} when that conversion fails.
     */
    private URI storeThumbnail(UUID id, File source, String mimeType) {
        File thumbnailFile = null;
        try {
            thumbnailFile = thumbnailGenerator.generateThumbnail(mimeType, source);
            if (thumbnailFile == null) {
                return null;
            }
            return storeThumbnailJpeg(id, thumbnailFile);
        } catch (Exception e) {
            log.warn("Failed to generate thumbnail for attachment {} ({}): {}", id, source.getName(), e.getMessage());
            return null;
        } finally {
            if (thumbnailFile != null) thumbnailFile.delete();
        }
    }

    /** Store a JPEG thumbnail for {@code id}, as JPEG XL when possible. */
    @Override
    public URI storeThumbnailJpeg(UUID id, File thumbnailJpeg) throws IOException {
        createDirectories(getDestinationDirectoryPath(id));
        var converted = jxlConverter.convert(thumbnailJpeg, AttachmentMimeTypes.IMAGE_JPEG);
        if (converted.isPresent()) {
            Path target = getDestinationDirectoryPath(id).resolve("thumbnail." + JxlConverter.JXL_EXTENSION);
            java.nio.file.Files.move(converted.get().jxlFile().toPath(), target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return URI.create("/" + id + "/thumbnail." + JxlConverter.JXL_EXTENSION);
        }
        Path target = getDestinationDirectoryPath(id).resolve("thumbnail.jpg");
        java.nio.file.Files.copy(thumbnailJpeg.toPath(), target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return URI.create("/" + id + "/thumbnail.jpg");
    }

    @Override
    public Path resolve(URI fileUri) {
        return Path.of(MOUNT_POINT_PATH + fileUri.getPath());
    }

    @Override
    public UploadedFileReference linkFile(UUID id, String mimeType, URI existingFileUri, URI existingThumbnailUri) {
        try {
            Path existingFilePath = Path.of(MOUNT_POINT_PATH + existingFileUri.getPath());
            
            String ext = Files.getFileExtension(existingFilePath.toFile().getName());
            Path destinationFilePath = Path.of(MOUNT_POINT_PATH + "/" + id + "/attachment" + (ext.isEmpty() ? "" : "." + ext));

            // Ensure parent directory exists
            createDirectories(destinationFilePath.getParent());

            // Thumbnail
            URI destinationThumbnailUri = null;
            if (existingThumbnailUri != null) {
                Path existingThumbnailPath = Path.of(MOUNT_POINT_PATH + existingThumbnailUri.getPath());
                if (existingThumbnailPath.toFile().exists()) {
                    String thumbnailName = existingThumbnailPath.getFileName().toString(); // thumbnail.jxl or .jpg
                    createLink(getDestinationDirectoryPath(id).resolve(thumbnailName), existingThumbnailPath);
                    destinationThumbnailUri = URI.create("/" + id + "/" + thumbnailName);
                }
            }

            // Main file
            createLink(destinationFilePath, existingFilePath);

            return UploadedFileReference.of(URI.create("/" + id + "/attachment" + (ext.isEmpty() ? "" : "." + ext)), destinationThumbnailUri, getStorageServiceId());
        } catch (IOException e) {
            log.error("Failed to link attachment file. Reason: {}", e.getMessage());

            throw new ServiceLogicException(AttachmentErrors.FILE_PROCESSING_FAILURE.getErrorMessage());
        }
    }

    private Path getDestinationFilePath(UUID id, File file) {
        String ext = Files.getFileExtension(file.getName());
        return Path.of(MOUNT_POINT_PATH + "/" + id + "/attachment" + (ext.isEmpty() ? "" : "." + ext));
    }

    private Path getDestinationDirectoryPath(UUID id) {
        return Path.of(MOUNT_POINT_PATH + "/" + id);
    }

    @Override
    public boolean removeFileDirectory(UUID id) {
        try {
            return FileSystemUtils.deleteRecursively(getDestinationDirectoryPath(id));
        } catch (IOException e) {
            throw new ServiceLogicException(AttachmentErrors.ATTACHMENT_FILE_DIRECTORY_REMOVE_FAILURE.getErrorMessage(id));
        }
    }

    @Override
    public String getStorageServiceId() {
        return "HostMountpointV1";
    }
}
