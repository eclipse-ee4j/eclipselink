/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.tools.weaving.jpa;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipException;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.internal.helper.Helper;
import org.eclipse.persistence.internal.jpa.deployment.ArchiveFactoryImpl;
import org.eclipse.persistence.internal.jpa.deployment.PersistenceUnitProcessor;
import org.eclipse.persistence.internal.jpa.weaving.AbstractStaticWeaveOutputHandler;
import org.eclipse.persistence.internal.jpa.weaving.StaticWeaveDirectoryOutputHandler;
import org.eclipse.persistence.internal.jpa.weaving.StaticWeaveJAROutputHandler;
import org.eclipse.persistence.internal.localization.ToStringLocalization;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.jpa.Archive;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;

/**
 * <p>
 * <b>Description</b>: The StaticWeaveProcessor controls the static weaving process.  It is invoked by both the command line
 * StaticWeave class and the StaticWeaveAntTask.
 * <p>
 * <b>Responsibilities</b>: Process the source classes, performs weaving as necessary out outputs to the target
 */
public class StaticWeaveProcessor {
    private URL source;
    private URL target;
    private URL persistenceInfo;
    private String persistenceXMLLocation;
    private Writer logWriter;
    private ClassLoader classLoader;
    private int logLevel = SessionLog.WARNING;
    private Boolean failOnError;

    /**
     * Constructs an instance of StaticWeaveProcessor
     * @param source the name of the location to be weaved
     * @param target the name of the location to be weaved to
     */
    public StaticWeaveProcessor(String source, String target)throws MalformedURLException{
        if (source != null) {
            this.source=new File(source).toURI().toURL();
        }
        if (target != null) {
            this.target=new File(target).toURI().toURL();
        }
    }

    /**
     * Constructs an instance of StaticWeaveProcessor
     * @param source the File object of the source to be weaved
     * @param target the File object of the target to be weaved to
     */
    public StaticWeaveProcessor(File source, File target)throws MalformedURLException {
        this.source=source.toURI().toURL();
        this.target=target.toURI().toURL();
    }

    /**
     * Constructs an instance of StaticWeaveProcessor
     * @param source the URL of the source to be weaved
     * @param target the URL of the target to be weaved to
     */
    public StaticWeaveProcessor(URL source, URL target){
        this.source = source;
        this.target = target;
    }

    /**
     * The method allows user to specify the output for the log message.
     * @param logWriter the location where the log message writes to. the default value is standard out
     */
    public void setLog(Writer logWriter){
        this.logWriter = logWriter;
    }

    /**
     * The method allows user to define nine levels EclipseLink logging.
     * @param level - the integer value of log level. default is WARNING.
     */
    public void setLogLevel(int level){
        this.logLevel = level;
    }

    /**
     * Set whether weaving fails if a managed class of the source could not be woven. All classes are processed before
     * it fails, so that the exception names each of them.
     * @param failOnError {@code true} to throw a {@link StaticWeaveException}, {@code false} to log a warning and to copy
     * the class unwoven. The target is written completely in both cases, with the original bytes of these classes.
     * The default is the system property {@link SystemProperties#WEAVING_STATIC_FAIL_ON_ERROR}, and
     * {@code true} without it.
     */
    public void setFailOnError(boolean failOnError) {
        this.failOnError = failOnError;
    }

    /**
     * Set the user classloader.
     */
    public void setClassLoader(ClassLoader classLoader){
        this.classLoader=classLoader;
    }

    /**
     * Set an explicitly identified URL of the location containing persistence.xml.
     * @param persistenceInfo the URL of the location containing persistence.xml, the URL
     * must point to the root of META-INF/persistence.xml
     */
    public void setPersistenceInfo(URL persistenceInfo){
        this.persistenceInfo = persistenceInfo;
    }

    /**
     * Set an explicitly identified the location containing persistence.xml.
     * @param persistenceInfoPath the path of the location containing persistence.xml, the path
     * must point to the root of META-INF/persistence.xml
     */
    public void setPersistenceInfo(String persistenceInfoPath) throws MalformedURLException{
        if (persistenceInfoPath != null){
            this.persistenceInfo = new File(persistenceInfoPath).toURI().toURL();
        }
    }

    public String getPersistenceXMLLocation() {
        return persistenceXMLLocation;
    }

    /**
     * Set a specific location to look for persistence.xml
     * by default we will look in META-INF/persistence.xml
     */
    public void setPersistenceXMLLocation(String persistenceXMLLocation) {
        this.persistenceXMLLocation = persistenceXMLLocation;
    }

    /**
     * Set an explicitly identified the location containing persistence.xml.
     * @param persistenceInfoFile the file containing persistence.xml, the file
     * should contain META-INF/persistence.xml
     */
    public void setPersistenceInfo(File persistenceInfoFile) throws MalformedURLException{
        if (persistenceInfoFile!=null){
            this.persistenceInfo=persistenceInfoFile.toURI().toURL();
        }
    }


    /**
     * This method performs weaving function on the class individually from the specified source.
     */
    public void performWeaving() throws URISyntaxException,MalformedURLException,IOException{
        preProcess();
        process();
    }

    /**
     * INTERNAL:
     * This method perform all necessary steps(verification, pre-build the target directory)
     * prior to the invocation of the weaving function.
     */
    private void preProcess() throws URISyntaxException,MalformedURLException{
        //Instantiate default session log
        AbstractSessionLog.getLog().setLevel(this.logLevel);
        if(logWriter!=null){
            AbstractSessionLog.getLog().setWriter(logWriter);
        }

        //Make sure the source is existing
        if(!(new File(Helper.toURI(source)).exists())){
            throw StaticWeaveException.missingSource();
        }

        URI targetURI = Helper.toURI(target);
        //Verification target and source, two use cases create warning or exception.
        //1. If source is directory and target is jar -
        //   This will lead unknown outcome, user attempt to use this tool to pack outcome into a Jar.
        //   Warning message will be logged, this is can be worked around by other utilities.
        //2. Both source and target are specified as a same jar -
        //   User was trying to perform weaving in same Jar which is not supported, an Exception will be thrown.
        if(isDirectory(source) && targetURI.toString().endsWith(".jar")){
            AbstractSessionLog.getLog().log(SessionLog.WARNING, SessionLog.WEAVER, ToStringLocalization.buildMessage("staticweave_processor_unknown_outcome", new Object[]{null}), null, false);
        }

        if(!isDirectory(source) && target.toString().equals(source.toString())){
            throw StaticWeaveException.weaveInplaceForJar(source.toString());
        }

        //pre-create target if it is directory and dose not exist.
        //Using the method File.isDirectory() is not enough to determine what the type(dir or jar)
        //of the target(specified by URL)that user want to create. File.isDirectory() will return false in
        //two possibilities, the location either is not directory or the location dose not exist.
        //Therefore pre-build of the directory target is required. Pre-build for the file(JAR) target
        //is not required since it gets built automatically by opening outputstream.
        File targetDir = new File(targetURI);
        if(!targetDir.exists()){
            if(!targetURI.toString().endsWith(".jar")){
                if (!targetDir.mkdirs()) {
                    AbstractSessionLog.getLog().log(AbstractSessionLog.FINE, AbstractSessionLog.WEAVER,
                            ToStringLocalization.buildMessage("staticweave_processor_dir_not_created", new Object[]{targetDir}));
                }
                //if directory fails to build, which may leads to unknown outcome since it will
                //be treated as single file in the class StaticWeaveHandler and automatically gets built
                //by outputstream.

                //re-assign URL.
                target = targetDir.toURI().toURL();
            }
        }
    }

    /**
     * INTERNAL:
     * The method performs weaving function
     */
    private void process() throws IOException,URISyntaxException{
        // Open the source first, so that nothing is written if it is not a jar file
        Archive sourceArchive;
        try {
            sourceArchive = (new ArchiveFactoryImpl()).createArchive(source, null, null);
        } catch (ZipException e) {
            throw StaticWeaveException.exceptionOpeningArchive(source, e);
        }

        // Instantiate output handler.
        AbstractStaticWeaveOutputHandler swoh;
        if (isDirectory(this.target)) {
            swoh= new StaticWeaveDirectoryOutputHandler(this.source,this.target);
        }else{
            swoh= new StaticWeaveJAROutputHandler(new JarOutputStream(new FileOutputStream(new File(Helper.toURI(this.target)))));
        }

        Map<String, Throwable> failures = new LinkedHashMap<>();

        if (sourceArchive != null) {
            try {
                // Instantiate classloader.
                ClassLoader parent = (this.classLoader == null)? Thread.currentThread().getContextClassLoader():this.classLoader;
                ClassLoader loader = new SourceClassLoader(getURLs(), sourceArchive, parent);

                // Instantiate the classtransformer, we check if the persistenceinfo URL has been specified.
                URL info = persistenceInfo != null ? persistenceInfo : source;
                StaticWeaveClassTransformer classTransformer = new StaticWeaveClassTransformer(info, persistenceXMLLocation, loader, this.logWriter, this.logLevel);

                // Starting process.
                Iterator<String> entries = sourceArchive.getEntries();
                while (entries.hasNext()){
                    String entryName = entries.next();
                    // Add a directory entry
                    swoh.addDirEntry(getDirectoryFromEntryName(entryName));

                    // Add a regular entry
                    JarEntry newEntry = new JarEntry(entryName);

                    try (InputStream entryInputStream = sourceArchive.getEntry(entryName)) {
                        // Ignore non-class files.
                        if (!entryName.endsWith(".class") || "module-info.class".equals(entryName)) {
                            swoh.addEntry(entryInputStream, newEntry);
                            continue;
                        }

                        // Weave the bytes of the source. Don't load the class: the class loader could find another
                        // version of it, and a class which is no entity may need classes which are not available.
                        byte[] classBytes = entryInputStream.readAllBytes();
                        String className = PersistenceUnitProcessor.buildClassNameFromEntryString(entryName);
                        byte[] wovenBytes = null;
                        try {
                            wovenBytes = classTransformer.weave(className, classBytes);
                            // A class may be woven only because it accesses fields of other managed classes
                            Throwable metadataFailure = wovenBytes == null || !classTransformer.isManaged(className)
                                    ? classTransformer.getMetadataFailure(className, classBytes) : null;
                            if (metadataFailure != null) {
                                failures.put(className, metadataFailure);
                                wovenBytes = null;
                            }
                        } catch (Throwable e) {
                            failures.put(className, e);
                        }

                        // If the class was not woven, copy it.
                        swoh.addEntry(newEntry, wovenBytes != null ? wovenBytes : classBytes);
                    }
                }
            } finally {
                sourceArchive.close();
                swoh.closeOutputStream();
            }
        }
        handleFailures(failures);
    }

    /**
     * Fail, or only log warnings, if managed classes could not be woven.
     */
    private void handleFailures(Map<String, Throwable> failures) {
        if (failures.isEmpty()) {
            return;
        }
        if (shouldFailOnError()) {
            throw StaticWeaveException.classesNotWoven(source.toString(), failures);
        }
        SessionLog log = AbstractSessionLog.getLog();
        failures.forEach((className, failure) -> {
            log.log(SessionLog.WARNING, SessionLog.WEAVER, "exception_while_weaving", className, failure.getLocalizedMessage());
            log.logThrowable(SessionLog.FINEST, SessionLog.WEAVER, failure);
        });
    }

    private boolean shouldFailOnError() {
        return failOnError != null ? failOnError
                : !"false".equalsIgnoreCase(PrivilegedAccessHelper.getSystemProperty(SystemProperties.WEAVING_STATIC_FAIL_ON_ERROR));
    }

    //Extract directory from entry name.
    public static String getDirectoryFromEntryName(String entryName){
        String result="";
        if (entryName==null ) {
            return result;
        }
        if(entryName.lastIndexOf('/')>=0){
            result=entryName.substring(0, entryName.lastIndexOf('/'))+File.separator;
        }
        return result;
    }

    /**
     * Determine whether or not the URL is pointing to directory.
     */
    private boolean isDirectory(URL url) throws URISyntaxException{
        File file = new File(Helper.toURI(url));
        if (file.isDirectory()) {
            return true;
        }else{
            return false;
        }
    }

    /**
     * Generate URL array for specified source and persistenceinfo.
     */
    private URL[] getURLs(){
        if((this.source!=null) && (this.persistenceInfo!=null)){
            return new URL[]{this.persistenceInfo,this.source};
        } else if(this.source!=null){
            return new URL[]{this.source};
        } else if (this.persistenceInfo!=null){
            return new URL[]{this.persistenceInfo};
        }
        return new URL[]{};
    }

    /**
     * Reads the class files of the source from the archive which has the bytes to weave, so that the metadata belongs to
     * them: the class path can have another version of the class, and the JVM caches the content of jar files.
     */
    private static final class SourceClassLoader extends URLClassLoader {

        private final Archive source;

        private SourceClassLoader(URL[] urls, Archive source, ClassLoader parent) {
            super(urls, parent);
            this.source = source;
        }

        @Override
        public InputStream getResourceAsStream(String name) {
            if (name.endsWith(".class")) {
                try {
                    InputStream stream = source.getEntry(name);
                    if (stream != null) {
                        return stream;
                    }
                } catch (IOException e) {
                    // The contract is to return null for a resource which can't be read
                    return null;
                }
            }
            return super.getResourceAsStream(name);
        }
    }
}
