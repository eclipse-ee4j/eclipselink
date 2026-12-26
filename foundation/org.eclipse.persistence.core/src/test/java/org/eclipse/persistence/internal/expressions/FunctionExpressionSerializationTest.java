/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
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
//     12/08/2026 - Doug Clarke
//       - Issue 3049: FunctionExpression serialization compatibility,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.expressions;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.util.Base64;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * FunctionExpression had no declared serialVersionUID before 5.0.3; it is pinned to the value
 * the JVM computed for the class on the 5.0 branch before issue 3049, so expressions serialized
 * by either version can be read by the other.
 */
class FunctionExpressionSerializationTest {

    /** {@code new ExpressionBuilder().get("name").toUpperCase()} serialized by the 5.0 branch at 21d519aa17. */
    private static final String EARLIER_UPPER_BASE64 =
            "rO0ABXNyAD9vcmcuZWNsaXBzZS5wZXJzaXN0ZW5jZS5pbnRlcm5hbC5leHByZXNzaW9ucy5GdW5jdGlvbkV4cHJlc3Npb25C"
            + "r5uJ3LiP+QIAA0wACGNoaWxkcmVudAAQTGphdmEvdXRpbC9MaXN0O0wACG9wZXJhdG9ydAA4TG9yZy9lY2xpcHNlL3BlcnNp"
            + "c3RlbmNlL2V4cHJlc3Npb25zL0V4cHJlc3Npb25PcGVyYXRvcjtMAApyZXN1bHRUeXBldAARTGphdmEvbGFuZy9DbGFzczt4"
            + "cgA7b3JnLmVjbGlwc2UucGVyc2lzdGVuY2UuaW50ZXJuYWwuZXhwcmVzc2lvbnMuQmFzZUV4cHJlc3Npb25yvoLuNe8OKQIA"
            + "AkwADmJhc2VFeHByZXNzaW9udAAwTG9yZy9lY2xpcHNlL3BlcnNpc3RlbmNlL2V4cHJlc3Npb25zL0V4cHJlc3Npb247TAAH"
            + "YnVpbGRlcnQAN0xvcmcvZWNsaXBzZS9wZXJzaXN0ZW5jZS9leHByZXNzaW9ucy9FeHByZXNzaW9uQnVpbGRlcjt4cgAub3Jn"
            + "LmVjbGlwc2UucGVyc2lzdGVuY2UuZXhwcmVzc2lvbnMuRXhwcmVzc2lvbq0FyjVG88k/AgADSQAIaGFzaENvZGVaABFzZWxl"
            + "Y3RJZk9yZGVyZWRCeVoAHnNob3VsZENyZWF0ZVNRTFNlbGVjdFN0YXRlbWVudHhwAAAAAAEAc3IAP29yZy5lY2xpcHNlLnBl"
            + "cnNpc3RlbmNlLmludGVybmFsLmV4cHJlc3Npb25zLlF1ZXJ5S2V5RXhwcmVzc2lvbqFB/BvSVeUOAgAIWgAKaGFzTWFwcGlu"
            + "Z1oAC2hhc1F1ZXJ5S2V5WgATaXNDbG9uZWRGb3JTdWJRdWVyeVoAHXNob3VsZFF1ZXJ5VG9NYW55UmVsYXRpb25zaGlwTAAM"
            + "YWxpYXNlZEZpZWxkdAA3TG9yZy9lY2xpcHNlL3BlcnNpc3RlbmNlL2ludGVybmFsL2hlbHBlci9EYXRhYmFzZUZpZWxkO0wA"
            + "BWluZGV4dAA+TG9yZy9lY2xpcHNlL3BlcnNpc3RlbmNlL2ludGVybmFsL2V4cHJlc3Npb25zL0luZGV4RXhwcmVzc2lvbjtM"
            + "ABVpc0F0dHJpYnV0ZUV4cHJlc3Npb250ABNMamF2YS9sYW5nL0Jvb2xlYW47TAAEbmFtZXQAEkxqYXZhL2xhbmcvU3RyaW5n"
            + "O3hyAD1vcmcuZWNsaXBzZS5wZXJzaXN0ZW5jZS5pbnRlcm5hbC5leHByZXNzaW9ucy5PYmplY3RFeHByZXNzaW9ukzTklOR6"
            + "wj8CAAhaAA5oYXNCZWVuQWxpYXNlZFoAEnNob3VsZFVzZU91dGVySm9pbloAKnNob3VsZFVzZU91dGVySm9pbkZvck11bHRp"
            + "dGFibGVJbmhlcml0YW5jZUwACWNhc3RDbGFzc3EAfgADTAASZGVyaXZlZEV4cHJlc3Npb25zcQB+AAFMAApqb2luU291cmNl"
            + "cQB+AAVMAAhvbkNsYXVzZXEAfgAFTAARb3V0ZXJKb2luRXhwSW5kZXh0ABNMamF2YS9sYW5nL0ludGVnZXI7eHIAO29yZy5l"
            + "Y2xpcHNlLnBlcnNpc3RlbmNlLmludGVybmFsLmV4cHJlc3Npb25zLkRhdGFFeHByZXNzaW9uzFuNEx8DSwwCAAVaABFoYXNC"
            + "ZWVuTm9ybWFsaXplZEwACmFzT2ZDbGF1c2V0ACxMb3JnL2VjbGlwc2UvcGVyc2lzdGVuY2UvaGlzdG9yeS9Bc09mQ2xhdXNl"
            + "O0wADWRlcml2ZWRGaWVsZHNxAH4AAUwADWRlcml2ZWRUYWJsZXNxAH4AAUwADHRhYmxlQWxpYXNlc3QAP0xvcmcvZWNsaXBz"
            + "ZS9wZXJzaXN0ZW5jZS9pbnRlcm5hbC9leHByZXNzaW9ucy9UYWJsZUFsaWFzTG9va3VwO3hxAH4ABAAAAAABAHNyADVvcmcu"
            + "ZWNsaXBzZS5wZXJzaXN0ZW5jZS5leHByZXNzaW9ucy5FeHByZXNzaW9uQnVpbGRlcsI74EcRxxecAgAGWgAbd2FzQWRkaXRp"
            + "b25Kb2luQ3JpdGVyaWFVc2VkWgAad2FzUXVlcnlDbGFzc1NldEludGVybmFsbHlMABBhbGlhc2VkVmlld1RhYmxldAA3TG9y"
            + "Zy9lY2xpcHNlL3BlcnNpc3RlbmNlL2ludGVybmFsL2hlbHBlci9EYXRhYmFzZVRhYmxlO0wACnF1ZXJ5Q2xhc3NxAH4AA0wA"
            + "CXN0YXRlbWVudHQAQUxvcmcvZWNsaXBzZS9wZXJzaXN0ZW5jZS9pbnRlcm5hbC9leHByZXNzaW9ucy9TUUxTZWxlY3RTdGF0"
            + "ZW1lbnQ7TAAJdmlld1RhYmxlcQB+ABV4cQB+AA4AAAAAAQBwcABwcHBwAAAAcHNyABNqYXZhLnV0aWwuQXJyYXlMaXN0eIHS"
            + "HZnHYZ0DAAFJAARzaXpleHAAAAABdwQAAAABcQB+ABN4cHBwAAFwcHBwcQB+ABcAcHBwcAAAAHBwcHBwAQEAAHBwcHQABG5h"
            + "bWVxAH4AF3NxAH4AGAAAAAF3BAAAAAFxAH4AE3hzcgA2b3JnLmVjbGlwc2UucGVyc2lzdGVuY2UuZXhwcmVzc2lvbnMuRXhw"
            + "cmVzc2lvbk9wZXJhdG9ynfArTTIOJjQCAApaAAhpc1ByZWZpeFoAC2lzUmVwZWF0aW5nSQAIc2VsZWN0b3JJAAR0eXBlWwAP"
            + "YXJndW1lbnRJbmRpY2VzdAACW0lbAA9kYXRhYmFzZVN0cmluZ3N0ABNbTGphdmEvbGFuZy9TdHJpbmc7TAASaXNCaW5kaW5n"
            + "U3VwcG9ydGVkcQB+AAxbAAtqYXZhU3RyaW5nc3EAfgAeTAAEbmFtZXEAfgANTAAJbm9kZUNsYXNzcQB+AAN4cAAAAAAAHAAA"
            + "AAVwcHNyABFqYXZhLmxhbmcuQm9vbGVhbs0gcoDVnPruAgABWgAFdmFsdWV4cAFwcHZxAH4AAHA=";

    @Test
    void serialVersionUidMatchesEarlierComputedValue() {
        assertEquals(4805230343843516409L, ObjectStreamClass.lookup(FunctionExpression.class).getSerialVersionUID());
    }

    /** The value of 5.0.2. */
    @Test
    void selectStatementSerialVersionUidIsUnchanged() {
        assertEquals(-2265325823302798817L, ObjectStreamClass.lookup(SQLSelectStatement.class).getSerialVersionUID());
    }

    @Test
    void readsFunctionExpressionSerializedByEarlierVersion() throws Exception {
        assertUpperOfName(deserialize(Base64.getDecoder().decode(EARLIER_UPPER_BASE64)));
    }

    @Test
    void roundTripsFunctionExpression() throws Exception {
        Expression upper = new ExpressionBuilder().get("name").toUpperCase();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ObjectOutputStream stream = new ObjectOutputStream(out)) {
            stream.writeObject(upper);
        }
        assertUpperOfName(deserialize(out.toByteArray()));
    }

    private static Object deserialize(byte[] bytes) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            return in.readObject();
        }
    }

    private static void assertUpperOfName(Object read) {
        FunctionExpression function = assertInstanceOf(FunctionExpression.class, read);
        assertEquals(ExpressionOperator.ToUpperCase, function.getOperator().getSelector());
        QueryKeyExpression name = assertInstanceOf(QueryKeyExpression.class, function.getChildren().get(0));
        assertEquals("name", name.getName());
    }
}
