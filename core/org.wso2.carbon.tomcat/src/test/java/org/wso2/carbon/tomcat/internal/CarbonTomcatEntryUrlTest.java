/*
 * Copyright (c) 2026, WSO2 LLC. (http://www.wso2.com).
 *
 * WSO2 LLC. licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.wso2.carbon.tomcat.internal;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;

/**
 * Tests the URL used to read a configuration file embedded in a packed web application.
 */
public class CarbonTomcatEntryUrlTest {

    private static final String CONTEXT_XML = "META-INF/context.xml";
    private static final String CONTEXT_XML_CONTENT = "<Context/>";

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void testEntryUrlResolvesWhenInstallationPathHasNoSpaces() throws Exception {

        assertEquals(CONTEXT_XML_CONTENT, read(CarbonTomcat.entryUrl(packedWebApp("plain"), CONTEXT_XML)));
    }

    @Test
    public void testEntryUrlResolvesWhenInstallationPathHasSpaces() throws Exception {

        assertEquals(CONTEXT_XML_CONTENT, read(CarbonTomcat.entryUrl(packedWebApp("dir with space"), CONTEXT_XML)));
    }

    @Test
    public void testEntryUrlResolvesWhenInstallationPathHasAnExclamationMark() throws Exception {

        assertEquals(CONTEXT_XML_CONTENT, read(CarbonTomcat.entryUrl(packedWebApp("install!"), CONTEXT_XML)));
    }

    @Test
    public void testEntryUrlResolvesWhenInstallationPathHasAnExclamationMarkAndSpaces() throws Exception {

        assertEquals(CONTEXT_XML_CONTENT, read(CarbonTomcat.entryUrl(packedWebApp("install ! dir"), CONTEXT_XML)));
    }

    private File packedWebApp(String directoryName) throws Exception {

        File war = new File(temporaryFolder.newFolder(directoryName), "app.war");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(war.toPath()))) {
            zip.putNextEntry(new ZipEntry(CONTEXT_XML));
            zip.write(CONTEXT_XML_CONTENT.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return war;
    }

    private String read(URL url) throws Exception {

        try (InputStream in = url.openStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
