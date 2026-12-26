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

// Contributors:
//     EclipseLink contributors - initial API and implementation
package example.model;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import jakarta.persistence.LockModeType;
import org.eclipse.persistence.sessions.coordination.Command;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.sql.BatchUpdateException;
import java.sql.SQLException;
import java.util.GregorianCalendar;
import java.util.Map;

/**
 * Application types for the remote filter tests.
 * They must not live in an EclipseLink or java package, or the filter allows them by prefix.
 */
public final class FilterTypes {
    private FilterTypes() {
    }

    public static class Value implements Serializable {
        private static final long serialVersionUID = 1L;
    }

    public static class Owner implements Serializable {
        private static final long serialVersionUID = 1L;
    }

    public static class Parent implements Serializable {
        private static final long serialVersionUID = 1L;
    }

    public static class Child extends Parent {
        private static final long serialVersionUID = 1L;
    }

    public static class CommandParent extends Command {
        private static final long serialVersionUID = 1L;

        @Override
        public void executeWithSession(AbstractSession session) {
        }
    }

    public static class ApplicationCommand extends CommandParent {
        private static final long serialVersionUID = 1L;
        public static boolean called;
        public Object nested;

        @Override
        public void executeWithSession(AbstractSession session) {
            called = true;
        }
    }

    /**
     * Application superclass of a command. Registration of the subclass
     * keeps this name readable on a command stream. A data read must reject
     * it before {@code readObject}.
     */
    public static class CallbackCommandParent extends Command {
        private static final long serialVersionUID = 1L;
        public static int reads;

        private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
            in.defaultReadObject();
            reads++;
        }

        @Override
        public void executeWithSession(AbstractSession session) {
        }
    }

    /**
     * Registered only as a command. Its {@code readObject} must not run on a data read.
     */
    public static class CallbackCommand extends CallbackCommandParent {
        private static final long serialVersionUID = 1L;
        public static int reads;

        private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
            in.defaultReadObject();
            reads++;
        }

        @Override
        public void executeWithSession(AbstractSession session) {
        }
    }

    /**
     * A command that is also a mapped class. Mapping it must not make it executable.
     */
    public static class GraphCommand extends Command {
        private static final long serialVersionUID = 1L;
        public static boolean called;

        @Override
        public void executeWithSession(AbstractSession session) {
            called = true;
        }
    }

    public static class CalendarHolder implements Serializable {
        private static final long serialVersionUID = 1L;
        public GregorianCalendar when;
    }

    public static class UnregisteredCommand extends Command {
        private static final long serialVersionUID = 1L;

        @Override
        public void executeWithSession(AbstractSession session) {
        }
    }

    public static class VendorDatabaseException extends DatabaseException {
        private static final long serialVersionUID = 1L;

        public VendorDatabaseException(SQLException exception) {
            super(exception);
        }
    }

    public static class VendorSqlException extends SQLException {
        private static final long serialVersionUID = 1L;

        public VendorSqlException() {
            super("test", "23505", 111);
        }
    }

    /**
     * A driver cause that does not extend SQLException.
     */
    public static class VendorCause extends Exception {
        private static final long serialVersionUID = 1L;

        public VendorCause() {
            super("Invalid identifier");
        }
    }

    public static class ApplicationFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ApplicationFailure(String message) {
            super(message);
        }
    }

    public static class ApplicationIOException extends IOException {
        private static final long serialVersionUID = 1L;
    }

    public static class VendorBatchException extends BatchUpdateException {
        private static final long serialVersionUID = 1L;

        public VendorBatchException(long[] counts) {
            super("batch", "42000", 7, counts, new VendorCause());
        }
    }

    public static class MappedFailure extends Exception {
        private static final long serialVersionUID = 1L;

        public MappedFailure(String message) {
            super(message);
        }
    }

    public static class FailureHolder implements Serializable {
        private static final long serialVersionUID = 1L;
        public MappedFailure failure;
    }

    public enum MapKey {
        FIRST
    }

    public static class MapOwner implements Serializable {
        private static final long serialVersionUID = 1L;
        public Map<MapKey, String> values;
    }

    public static class Amount implements Serializable {
        private static final long serialVersionUID = 1L;
        public String text;

        public Amount(String text) {
            this.text = text;
        }
    }

    public static class ColumnValue implements Serializable {
        private static final long serialVersionUID = 1L;
    }

    public static class VendorError extends SQLException {
        private static final long serialVersionUID = 1L;
    }

    public static class ParentCommand extends Command {
        private static final long serialVersionUID = 1L;
        public static boolean ran;

        @Override
        public void executeWithSession(AbstractSession session) {
            ran = true;
        }
    }

    public static class ChildCommand extends ParentCommand {
        private static final long serialVersionUID = 1L;
        public static boolean ran;

        @Override
        public void executeWithSession(AbstractSession session) {
            ran = true;
        }
    }

    public static class TrunkCommand extends Command {
        private static final long serialVersionUID = 1L;
        public static boolean ran;

        @Override
        public void executeWithSession(AbstractSession session) {
            ran = true;
        }
    }

    public static class LeafCommand extends TrunkCommand {
        private static final long serialVersionUID = 1L;
        public static boolean ran;

        @Override
        public void executeWithSession(AbstractSession session) {
            ran = true;
        }
    }

    public static class SideCommand extends TrunkCommand {
        private static final long serialVersionUID = 1L;
        public static boolean ran;

        @Override
        public void executeWithSession(AbstractSession session) {
            ran = true;
        }
    }

    public static class SproutCommand extends LeafCommand {
        private static final long serialVersionUID = 1L;
        public static boolean ran;

        @Override
        public void executeWithSession(AbstractSession session) {
            ran = true;
        }
    }

    /**
     * A value hidden behind a {@code Serializable} field. The descriptor does not name it.
     */
    public static class Money implements Serializable {
        private static final long serialVersionUID = 1L;
        public int cents;

        public Money(int cents) {
            this.cents = cents;
        }
    }

    public static class Coin extends Money {
        private static final long serialVersionUID = 1L;

        public Coin(int cents) {
            super(cents);
        }
    }

    public enum Currency {
        USD,
        EUR
    }

    /**
     * A mapped value whose serialized form names an application enum.
     */
    public static class Price implements Serializable {
        private static final long serialVersionUID = 1L;
        public int cents;
        public Currency currency;

        public Price(int cents, Currency currency) {
            this.cents = cents;
            this.currency = currency;
        }
    }

    public static class UnregisteredPayload implements Serializable {
        private static final long serialVersionUID = 1L;
    }

    /**
     * Used only to prove a process serialization filter still rejects a registered value.
     */
    public static class MarkedValue implements Serializable {
        private static final long serialVersionUID = 1L;
        public int n;
    }

    /**
     * A byte array larger than the remote communication cap.
     */
    public static class WideValue implements Serializable {
        private static final long serialVersionUID = 1L;
        public byte[] bytes;

        public WideValue(int size) {
            bytes = new byte[size];
            if (size > 0) {
                bytes[0] = 7;
            }
        }
    }

    /**
     * Holds a platform enum from {@code jakarta.persistence}. The package prefix
     * must still allow that nested class on a column read.
     */
    public static class ModeHolder implements Serializable {
        private static final long serialVersionUID = 1L;
        public LockModeType mode;
    }

    /**
     * Registered as data only. That must not make it executable.
     */
    public static class DataCommand extends Command {
        private static final long serialVersionUID = 1L;
        public static boolean ran;

        @Override
        public void executeWithSession(AbstractSession session) {
            ran = true;
        }
    }
}
