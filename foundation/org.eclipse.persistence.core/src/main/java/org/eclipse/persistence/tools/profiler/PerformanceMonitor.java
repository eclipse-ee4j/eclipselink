/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2011, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     James Sutherland (Oracle) - initial API and implementation
//     12/29/2026 - Doug Clarke
//       - #3512: document enabling, statistics, output and profile weight,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.tools.profiler;

import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sessions.DataRecord;
import org.eclipse.persistence.sessions.SessionProfiler;

import java.io.IOException;
import java.io.Serializable;
import java.io.StringWriter;
import java.text.NumberFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <p><b>Purpose</b>: A tool used to provide performance monitoring information in a server environment.
 * <p>
 * The monitor keeps cumulative statistics for the whole session, from all threads, with low
 * overhead. Use it to monitor a server, many threads or a long-running process. To look at
 * the time of each single query, use {@link PerformanceProfiler} instead.
 *
 * <p><b>Enabling the monitor</b>
 * <p>
 * In JPA, set the {@link org.eclipse.persistence.config.PersistenceUnitProperties#PROFILER
 * eclipselink.profiler} property to
 * {@link org.eclipse.persistence.config.ProfilerType#PerformanceMonitor PerformanceMonitor}:
 * {@snippet lang="xml" :
 * <property name="eclipselink.profiler" value="PerformanceMonitor"/>
 * }
 * With the native API, or in a session customizer, set it on the session with
 * {@code session.setProfiler(new PerformanceMonitor())}. At run time, get it with
 * {@code (PerformanceMonitor) session.getProfiler()}.
 *
 * <p><b>Statistics</b>
 * <p>
 * Each statistic has a name made of its kind and the operation, with the names of the
 * {@link org.eclipse.persistence.sessions.SessionProfiler} constants:
 * <ul>
 * <li>{@code Info:} - informational values, such as {@code Info:SessionName} and
 * {@code Info:LoginTime}.
 * <li>{@code Counter:} - the number of times an operation happened, such as
 * {@code Counter:CacheHits}, {@code Counter:UnitOfWorkCommits} or {@code Counter:ReadAllQuery}.
 * <li>{@code Timer:} - the total time of an operation, in nanoseconds, such as
 * {@code Timer:StatementExecute} or {@code Timer:ReadAllQuery}.
 * </ul>
 * Counters and timers are kept in total, by query class, and by query. A query is named by
 * its class, the name of its entity class and its query name, for example
 * {@code Timer:ReadAllQuery:example.Employee:Employee.findAll:StatementExecute} for the
 * named query {@code Employee.findAll}. Dividing a timer by the counter of the same
 * operation gives the average time, for example {@code Timer:ReadAllQuery} divided by
 * {@code Counter:ReadAllQuery}.
 * <p>
 * Read a statistic in Java with {@link #getOperationTime(String)}, or all of them with
 * {@link #getOperationTimings()}:
 * {@snippet :
 * PerformanceMonitor monitor = (PerformanceMonitor) session.getProfiler();
 * Long time = (Long) monitor.getOperationTime("Timer:ReadAllQuery");
 * Long count = (Long) monitor.getOperationTime("Counter:ReadAllQuery");
 * long averageNanos = (time == null || count == null) ? 0 : time / count;
 * }
 * A statistic that was never recorded, for example because of the profile weight, is
 * {@code null}.
 *
 * <p><b>Output</b>
 * <p>
 * The monitor writes all the statistics, sorted by name, to the log writer of the session
 * ({@link org.eclipse.persistence.sessions.Session#getLog()}) whatever the log level is.
 * With the profile weight {@code HEAVY} or {@code ALL}, it checks after each query whether
 * {@link #getDumpTime() the dump time} (60000 ms by default) has passed since the last dump,
 * so the dump appears with the first query after that time. With {@code NORMAL} there is no
 * automatic dump. Call {@link #dumpResults()} to write it at any time, or
 * {@link #setDumpTime(long)} with {@link Long#MAX_VALUE} to stop the periodic dump.
 *
 * <p><b>Profile weight</b>
 * <p>
 * {@link #setProfileWeight(int)} sets what is recorded, with the
 * {@link org.eclipse.persistence.sessions.SessionProfiler} weights:
 * <ul>
 * <li>{@code NONE} records nothing.
 * <li>{@code NORMAL} records the {@code Info} and {@code Counter} statistics, but no timers
 * and no query execution counts.
 * <li>{@code HEAVY} adds the query counts and times, such as {@code Counter:ReadAllQuery} and
 * {@code Timer:ReadAllQuery}, and the timers of operations such as {@code Caching} and
 * {@code ConnectionManagement}.
 * <li>{@code ALL} (the default) also records the statement-level timers:
 * {@code SqlGeneration}, {@code SqlPrepare}, {@code StatementExecute}, {@code RowFetch},
 * {@code ObjectBuilding}, {@code QueryPreparation} and the remote session timers.
 * </ul>
 *
 * @see PerformanceProfiler
 * @see QueryMonitor
 * @since EclipseLink 2.2
 * @author James Sutherland
 */
public class PerformanceMonitor implements Serializable, Cloneable, SessionProfiler {
    protected static final String COUNTER = "Counter:";
    protected static final String TIMER = "Timer:";

    transient protected AbstractSession session;
    protected Map<String, Object> operationTimings;
    protected Map<Integer, Map<String, Long>> operationStartTimesByThread;//facilitates concurrency
    protected long lastDumpTime;
    protected long dumpTime;
    protected int profileWeight;

    /**
     * PUBLIC:
     * Create a new profiler.
     * The profiler can be registered with a session to log performance information on queries.
     */
    public PerformanceMonitor() {
        this.operationTimings = new ConcurrentHashMap<>();
        this.operationStartTimesByThread = new ConcurrentHashMap<>();
        this.lastDumpTime = System.currentTimeMillis();
        this.dumpTime = 60000; // 1 minute
        this.profileWeight = SessionProfiler.ALL;
    }

    /**
     * Return the number of milliseconds after which the monitor results should be logged.
     */
    public long getDumpTime() {
        return dumpTime;
    }

    /**
     * Set the number of milliseconds after which the monitor results should be logged.
     */
    public void setDumpTime(long dumpTime) {
        this.dumpTime = dumpTime;
    }

    @Override
    public PerformanceMonitor clone() {
        try {
            return (PerformanceMonitor)super.clone();
        } catch (CloneNotSupportedException exception) {
            throw new InternalError();
        }
    }

    /**
     * Log the results after a set amount of time has passed.
     */
    public void checkDumpTime() {
        if ((System.currentTimeMillis() - this.lastDumpTime) > this.dumpTime) {
            dumpResults();
        }
    }

    /**
     * Log the results to the session's log (by default {@code System.out}) and flush it.
     */
    public void dumpResults() {
        this.lastDumpTime = System.currentTimeMillis();
        StringWriter writer = new StringWriter();
        writer.write("\nPerformance Monitor:");
        writer.write(String.valueOf(this.lastDumpTime));
        writer.write("\nOperation\tValue (ns)\n");
        Set<String> operations = new TreeSet<>(this.operationTimings.keySet());
        NumberFormat formater = NumberFormat.getInstance();
        for (String operation : operations) {
            Object value = this.operationTimings.get(operation);
            if (value == null) {
                value = 0L;
            }
            writer.write(operation);
            writer.write("\t");
            if (value instanceof Long) {
                writer.write(formater.format(value));
            } else {
                writer.write(value.toString());
            }
            writer.write("\n");
        }
        try {
            this.session.getLog().write(writer.toString());
            this.session.getLog().flush();
        } catch (IOException error) {
            // ignore
        }
    }

    /**
     * INTERNAL:
     * End the operation timing.
     */
    @Override
    public void endOperationProfile(String operationName) {
        if (this.profileWeight < SessionProfiler.HEAVY) {
            return;
        }
        long endTime = System.nanoTime();
        Long startTime = getOperationStartTimes().get(operationName);
        if (startTime == null) {
            return;
        }
        long time = endTime - startTime;

        synchronized (this.operationTimings) {
            Long totalTime = (Long)this.operationTimings.get(operationName);
            if (totalTime == null) {
                this.operationTimings.put(operationName, time);
            } else {
                this.operationTimings.put(operationName, totalTime + time);
            }
        }
    }

    /**
     * INTERNAL:
     * End the operation timing.
     */
    @Override
    public void endOperationProfile(String operationName, DatabaseQuery query, int weight) {
        if (this.profileWeight < weight) {
            return;
        }
        endOperationProfile(operationName);
        if (query != null) {
            endOperationProfile(TIMER + query.getMonitorName() + ":" + operationName.substring(TIMER.length()));
        }
    }

    protected Map<String, Long> getOperationStartTimes() {
        Integer threadId = Thread.currentThread().hashCode();
        return this.operationStartTimesByThread.computeIfAbsent(threadId, k -> new ConcurrentHashMap<>());
    }

    protected Map<Integer, Map<String, Long>> getOperationStartTimesByThread() {
        return operationStartTimesByThread;
    }

    public Object getOperationTime(String operation) {
        return this.operationTimings.get(operation);
    }

    public Map<String, Object> getOperationTimings() {
        return operationTimings;
    }

    public AbstractSession getSession() {
        return session;
    }

    /**
     * INTERNAL:
     * Monitoring is done on the endOperation only.
     */
    @Override
    public Object profileExecutionOfQuery(DatabaseQuery query, DataRecord row, AbstractSession session) {
        if (this.profileWeight < SessionProfiler.HEAVY) {
            return session.internalExecuteQuery(query, (AbstractRecord)row);
        }
        startOperationProfile(TIMER + query.getMonitorName());
        startOperationProfile(TIMER + query.getClass().getSimpleName());
        occurred(COUNTER + query.getClass().getSimpleName(), session);
        occurred(COUNTER + query.getMonitorName(), session);
        try {
            return session.internalExecuteQuery(query, (AbstractRecord)row);
        } finally {
            endOperationProfile(TIMER + query.getMonitorName());
            endOperationProfile(TIMER + query.getClass().getSimpleName());
            checkDumpTime();
        }
    }

    @Override
    public void setSession(org.eclipse.persistence.sessions.Session session) {
        this.session = (AbstractSession)session;
    }

    /**
     * INTERNAL:
     * Start the operation timing.
     */
    @Override
    public void startOperationProfile(String operationName) {
        getOperationStartTimes().put(operationName, System.nanoTime());
    }

    /**
     * INTERNAL:
     * Start the operation timing.
     */
    @Override
    public void startOperationProfile(String operationName, DatabaseQuery query, int weight) {
        if (this.profileWeight < weight) {
            return;
        }
        startOperationProfile(operationName);
        if (query != null) {
            startOperationProfile(TIMER + query.getMonitorName() + ":" + operationName.substring(TIMER.length()));
        }
    }

    @Override
    public void update(String operationName, Object value) {
        this.operationTimings.put(operationName, value);
    }

    @Override
    public void occurred(String operationName, AbstractSession session) {
        if (this.profileWeight < SessionProfiler.NORMAL) {
            return;
        }
        synchronized (this.operationTimings) {
            Long occurred = (Long)this.operationTimings.get(operationName);
            if (occurred == null) {
                this.operationTimings.put(operationName, 1L);
            } else {
                this.operationTimings.put(operationName, occurred + 1);
            }
        }
    }

    @Override
    public void occurred(String operationName, DatabaseQuery query, AbstractSession session) {
        if (this.profileWeight < SessionProfiler.NORMAL) {
            return;
        }
        occurred(operationName, session);
        occurred(COUNTER + query.getMonitorName() + ":" + operationName.substring(COUNTER.length()), session);
    }

    /**
     * Set the level of profiling.
     * One of ALL, HEAVY, NORMAL, NONE.
     * The higher the level, the more operations are profiled.
     * @see SessionProfiler
     */
    @Override
    public void setProfileWeight(int profileWeight) {
        this.profileWeight = profileWeight;
    }

    /**
     * Return the level of profiling.
     * One of ALL, HEAVY, NORMAL, NONE.
     * @see SessionProfiler
     */
    @Override
    public int getProfileWeight() {
        return profileWeight;
    }

    @Override
    public void initialize() {
    }
}
