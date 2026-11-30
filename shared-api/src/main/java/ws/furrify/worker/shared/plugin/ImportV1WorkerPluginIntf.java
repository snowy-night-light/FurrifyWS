/*
 * Copyright © 2026 FurrifyWS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ws.furrify.worker.shared.plugin;

import io.swagger.v3.oas.annotations.media.Schema;
import ws.furrify.worker.model.WorkerPluginResults;

import java.io.File;
import java.util.UUID;

@Schema(type = "string")
public interface ImportV1WorkerPluginIntf extends WorkerPluginIntf {
    /**
     * Validates the provided file against the plugin's required schema.
     * 
     * @param file The file to validate
     * @return true if the file is valid according to the schema, false otherwise
     */
    boolean validateSchema(File file);

    /**
     * Loads all data from selected schema and files into respective services.
     * 
     * @param file                  The archive file containing the data to load
     * @param downloadExternalMedia download images the imported data links to (covers, avatars, chapter images)
     * @param retryAllMissingMedia  after the import, retry every media of the library that could not be stored
     *                              before, from this or earlier imports
     */
    WorkerPluginResults loadSchemaDataIntoLibrary(File file, UUID libraryId, boolean downloadExternalMedia, boolean retryAllMissingMedia);

    /**
     * List extensions allowed to run with this plugin.
     */
    String[] getAllowedExtensions();
}
