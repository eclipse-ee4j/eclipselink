/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2021 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.internal.jpa.weaving;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.util.jar.JarEntry;

import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.internal.localization.ToStringLocalization;
import org.eclipse.persistence.logging.AbstractSessionLog;

/**
 * The class provides a set of methods to pack passed-in entries into the sepcified archive file.
 * the class handle directory output.
 */
public class StaticWeaveDirectoryOutputHandler extends AbstractStaticWeaveOutputHandler{
    private URL source=null;
    private URL target=null;


    /**
     * Construct an instance of StaticWeaveDirectoryOutputHandler.
     */
    public StaticWeaveDirectoryOutputHandler(URL source,URL target){
        this.source=source;
        this.target=target;
    }
    /**
     * create directory into target directory.
     */
    @Override
    public void addDirEntry(String dirPath)throws IOException {
       File file = getTargetFile(dirPath);
       if (!file.exists()){
           if (!file.mkdirs()) {
               AbstractSessionLog.getLog().log(AbstractSessionLog.FINE, AbstractSessionLog.WEAVER,
                       ToStringLocalization.buildMessage("staticweave_processor_dir_not_created", new Object[] {file}));
           }
       }
    }

    /**
     * Write entry bytes into target, this method is usually invoked  if class has been tranformed
     */
    @Override
    public void addEntry(JarEntry targetEntry,byte[] entryBytes)throws IOException{
        try (FileOutputStream fos = new FileOutputStream(getTargetFile(targetEntry.getName()))) {
            fos.write(entryBytes);
        }
    }

    /**
     * Write entry into target, this method usually copy original class into target.
     */
    @Override
    public void addEntry(InputStream jis,JarEntry entry) throws IOException,URISyntaxException {
        File file = getTargetFile(entry.getName());
        if (isSourceEntry(file, entry.getName())) {
            // Read everything before the file is opened for writing
            addEntry(entry, jis.readAllBytes());
        } else {
            try (FileOutputStream fos = new FileOutputStream(file)) {
                jis.transferTo(fos);
            }
        }
    }

    // Whether the file to write is the one which is read, as it is when a directory is woven in place
    private boolean isSourceEntry(File file, String name) throws IOException, URISyntaxException {
        File sourceEntry = new File(new File(Helper.toURI(this.source)), name);
        return file.exists() && sourceEntry.exists() && Files.isSameFile(file.toPath(), sourceEntry.toPath());
    }

    private File getTargetFile(String name) throws IOException {
        File directory;
        try {
            directory = new File(Helper.toURI(this.target)).getAbsoluteFile();
        } catch (URISyntaxException e) {
            throw new IOException(e);
        }
        File file = new File(directory, name);
        // The name of an entry of a jar file can contain ".."
        if (!file.toPath().normalize().startsWith(directory.toPath().normalize())) {
            throw new IOException("The entry " + name + " is outside of the target directory " + directory);
        }
        return file;
    }
}
