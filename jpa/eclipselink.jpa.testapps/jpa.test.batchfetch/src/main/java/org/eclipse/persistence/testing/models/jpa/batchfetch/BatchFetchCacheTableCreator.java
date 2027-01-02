/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2025 Oracle and/or its affiliates. All rights reserved.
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

package org.eclipse.persistence.testing.models.jpa.batchfetch;

import org.eclipse.persistence.tools.schemaframework.FieldDefinition;
import org.eclipse.persistence.tools.schemaframework.TableCreator;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;

public class BatchFetchCacheTableCreator extends TableCreator {
    public BatchFetchCacheTableCreator() {
        setName("BatchFetchCacheProject");

        addTableDefinition(buildParentTable());
        addTableDefinition(buildChildTable());
        addTableDefinition(buildPlaceTable());
        addTableDefinition(buildTicketTable());
        addTableDefinition(buildTopicTable());
        addTableDefinition(buildTopicVisitsTable("BATCH_IN_CACHE_TOPIC_LIST"));
        addTableDefinition(buildTopicVisitsTable("BATCH_IN_CACHE_TOPIC_SET"));
        addTableDefinition(buildTokenTable());
        addTableDefinition(buildBadgeTable());
        addTableDefinition(buildDeskTable());
        addTableDefinition(buildVisitTable());
    }

    public TableDefinition buildParentTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_PARENT");

        FieldDefinition fieldID = new FieldDefinition();
        fieldID.setName("ID");
        fieldID.setTypeName("NUMBER");
        fieldID.setSize(19);
        fieldID.setSubSize(0);
        fieldID.setIsPrimaryKey(true);
        fieldID.setIsIdentity(true);
        fieldID.setShouldAllowNull(false);
        table.addField(fieldID);

        return table;
    }


    public TableDefinition buildChildTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_CHILD");

        FieldDefinition fieldID = new FieldDefinition();
        fieldID.setName("ID");
        fieldID.setTypeName("NUMBER");
        fieldID.setSize(19);
        fieldID.setSubSize(0);
        fieldID.setIsPrimaryKey(true);
        fieldID.setIsIdentity(true);
        fieldID.setShouldAllowNull(false);
        table.addField(fieldID);

        FieldDefinition fieldParent = new FieldDefinition();
        fieldParent.setName("PARENT_ID");
        fieldParent.setTypeName("NUMBER");
        fieldParent.setSize(19);
        fieldParent.setSubSize(0);
        fieldParent.setIsPrimaryKey(false);
        fieldParent.setIsIdentity(false);
        fieldParent.setShouldAllowNull(false);
        fieldParent.setForeignKeyFieldName("BATCH_IN_CACHE_PARENT.ID");
        table.addField(fieldParent);

        return table;

    }

    public TableDefinition buildPlaceTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_PLACE");
        table.addPrimaryKeyField("COUNTRY", String.class, 10);
        table.addPrimaryKeyField("NUM", Long.class);
        return table;
    }

    public TableDefinition buildTicketTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_TICKET");
        table.addPrimaryKeyField("PARENT_ID", Long.class);
        table.addField("CODE", String.class, 10);
        table.addField("TOPIC_ID", Long.class);
        return table;
    }

    public TableDefinition buildTopicTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_TOPIC");
        table.addPrimaryKeyField("ID", Long.class);
        table.addField("NAME", String.class, 10);
        table.addField("MAIN_TOPIC_NAME", String.class, 10);
        return table;
    }

    public TableDefinition buildTopicVisitsTable(String name) {
        TableDefinition table = new TableDefinition();
        table.setName(name);
        table.addField("TOPIC_ID", Long.class);
        table.addField("VISIT_ID", Long.class);
        return table;
    }

    public TableDefinition buildTokenTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_TOKEN");
        table.addPrimaryKeyField("ID", Long.class);
        table.addField("CODE", String.class, 10);
        return table;
    }

    public TableDefinition buildBadgeTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_BADGE");
        table.addPrimaryKeyField("ID", Long.class);
        table.addField("OWNER_ID", Long.class);
        return table;
    }

    public TableDefinition buildDeskTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_DESK");
        table.addPrimaryKeyField("ID", Long.class);
        table.addField("BADGE_OWNER_ID", Long.class);
        return table;
    }

    public TableDefinition buildVisitTable() {
        TableDefinition table = new TableDefinition();
        table.setName("BATCH_IN_CACHE_VISIT");
        table.addPrimaryKeyField("ID", Long.class);
        table.addField("PARENT_ID", Long.class);
        table.addField("HOST_ID", Long.class);
        table.addField("PLACE_COUNTRY", String.class, 10);
        table.addField("PLACE_NUM", Long.class);
        table.addField("TICKET_ID", Long.class);
        table.addField("TICKET_CODE", String.class, 10);
        table.addField("TOPIC_ID", Long.class);
        table.addField("TOKEN_CODE", String.class, 10);
        table.addField("DESK_BADGE_OWNER_ID", Long.class);
        return table;
    }

}
