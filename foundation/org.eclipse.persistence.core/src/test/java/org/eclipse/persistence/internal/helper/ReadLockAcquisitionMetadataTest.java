/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.helper;

import java.util.Locale;

import org.eclipse.persistence.internal.helper.type.ReadLockAcquisitionMetadata;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.localization.TraceLocalization;
import org.eclipse.persistence.internal.localization.i18n.TraceLocalizationResource_tlh;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every read lock on a cache key records where it was taken. Without a stack trace, the text which says so is only
 * looked up when somebody asks for it, because the locks are taken all the time and the text is hardly ever shown.
 */
public class ReadLockAcquisitionMetadataTest {

    private static final String NO_STACK_TRACE = "concurrency_util_read_lock_acquisition_metadata";

    private final ReadLockTestFixture fixture = new ReadLockTestFixture();
    private final boolean stackTraceAllowed = ConcurrencyUtil.SINGLETON.isAllowTakingStackTraceDuringReadLockAcquisition();
    private final Locale defaultLocale = Locale.getDefault();

    @BeforeEach
    public void withoutStackTrace() {
        ConcurrencyUtil.SINGLETON.setAllowTakingStackTraceDuringReadLockAcquisition(false);
    }

    @AfterEach
    public void cleanUp() {
        Locale.setDefault(defaultLocale);
        ConcurrencyUtil.SINGLETON.setAllowTakingStackTraceDuringReadLockAcquisition(stackTraceAllowed);
        fixture.cleanUp();
    }

    /** Take a read lock and return what was recorded for it. */
    private ReadLockAcquisitionMetadata lock() {
        CacheKey key = fixture.locked(1);
        ReadLockAcquisitionMetadata metadata = ConcurrencyManager.getReadLockManager(Thread.currentThread())
                .getMapThreadToReadLockAcquisitionMetadata().get(Thread.currentThread().getId()).get(0);
        assertEquals(key, metadata.getCacheKeyWhoseNumberOfReadersThreadIsIncrementing());
        return metadata;
    }

    @Test
    public void saysThatThereIsNoStackTrace() {
        ReadLockAcquisitionMetadata metadata = lock();

        String message = TraceLocalization.buildMessage(NO_STACK_TRACE);
        assertNotEquals(NO_STACK_TRACE, message);
        assertEquals(message, metadata.getCurrentThreadStackTraceInformation());
        assertEquals(0L, metadata.getCurrentThreadStackTraceInformationCpuTimeCostMs());
        assertTrue(metadata.toString().contains("currentThreadStackTraceInformation=" + message), metadata.toString());
    }

    /** The text is not looked up when the lock is taken, and it is in the language used when it is shown. */
    @Test
    public void looksUpTheTextWhenItIsShown() {
        ReadLockAcquisitionMetadata metadata = lock();

        Locale.setDefault(Locale.forLanguageTag("tlh"));

        assertEquals(TraceLocalizationResource_tlh.NO_STACK_TRACE, metadata.getCurrentThreadStackTraceInformation());
    }

    /** The report about a thread which waits for too long shows the text once, and refers to it for the other locks. */
    @Test
    public void reportShowsTheTextOnce() {
        CacheKey key = fixture.locked(1);
        fixture.locked(2);

        String report = ConcurrencyUtil.SINGLETON.currentThreadIsStuckForSomeTimeProduceTinyLogMessage(1L, key,
                new DeferredLockManager(), ConcurrencyManager.getReadLockManager(Thread.currentThread()));

        String message = TraceLocalization.buildMessage(NO_STACK_TRACE);
        int first = report.indexOf(message);
        assertTrue(first >= 0, report);
        assertEquals(first, report.lastIndexOf(message), report);
    }

    @Test
    public void keepsTheStackTraceIfItIsAllowed() {
        ConcurrencyUtil.SINGLETON.setAllowTakingStackTraceDuringReadLockAcquisition(true);

        String stackTrace = lock().getCurrentThreadStackTraceInformation();

        assertTrue(stackTrace.contains("keepsTheStackTraceIfItIsAllowed"), stackTrace);
    }
}
