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
package org.eclipse.persistence.jpa.test.query.model;

import java.sql.Timestamp;
import java.util.Date;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Converter;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "ENUM_FUNCTION_ENTITY")
public class EnumFunctionEntity {

    @Id
    @Column(name = "ID")
    private Integer id;

    @Enumerated(EnumType.STRING)
    @Column(name = "STATUS", length = 16)
    private EnumFunctionStatus status;

    @Enumerated(EnumType.ORDINAL)
    @Column(name = "STATUS_ORD")
    private EnumFunctionStatus ordinalStatus;

    // No declared length: the Db2 printing of a converted CASE result must size its VARCHAR
    // cast from the value itself (review of PR #2850).
    @Column(name = "VAL")
    private String val;

    // A String attribute whose mapping converts every value: compared with an expression used
    // twice, it shows a conversion that leaked from one use of that expression to the other.
    @Convert(converter = PrefixedStringConverter.class)
    @Column(name = "CONVERTED_VAL", length = 64)
    private String convertedVal;

    // A temporal attribute with a converter that changes the value it is given: the value must
    // be converted on a copy, the object of the application may not be modified (issue #2982).
    @Convert(converter = NormalizingDateConverter.class)
    @Column(name = "DATE_VAL")
    private Date dateVal;

    // A nullable plain Integer column: the first argument of a COALESCE whose fallback carries
    // a conversion of its own (review of PR #2850).
    @Column(name = "OPTIONAL_NUM")
    private Integer optionalNum;

    // A Number attribute with a converter of its own: a value wired to it by the caller keeps
    // that conversion inside a function, the mapping inferred for another argument of the
    // function must not replace it (review of PR #2850).
    @Convert(converter = AddHundredConverter.class)
    @Column(name = "MAPPED_NUM")
    private Number mappedNum;

    // An Integer attribute with a converter of its own: a parameter of a CASE, COALESCE or
    // NULLIF compared with it must be converted through the mapping, decided when the value
    // is bound (review of PR #2850).
    @Convert(converter = CentsConverter.class)
    @Column(name = "PRICE")
    private Integer price;

    public EnumFunctionEntity() {
    }

    public EnumFunctionEntity(Integer id, EnumFunctionStatus status) {
        this.id = id;
        this.status = status;
        this.ordinalStatus = status;
    }

    public EnumFunctionEntity(Integer id, String val, String convertedVal) {
        this.id = id;
        this.val = val;
        this.convertedVal = convertedVal;
    }

    public Integer getId() {
        return id;
    }

    public void setId(Integer id) {
        this.id = id;
    }

    public EnumFunctionStatus getStatus() {
        return status;
    }

    public void setStatus(EnumFunctionStatus status) {
        this.status = status;
    }

    public EnumFunctionStatus getOrdinalStatus() {
        return ordinalStatus;
    }

    public void setOrdinalStatus(EnumFunctionStatus ordinalStatus) {
        this.ordinalStatus = ordinalStatus;
    }

    public String getVal() {
        return val;
    }

    public void setVal(String val) {
        this.val = val;
    }

    public String getConvertedVal() {
        return convertedVal;
    }

    public void setConvertedVal(String convertedVal) {
        this.convertedVal = convertedVal;
    }

    public Date getDateVal() {
        return dateVal;
    }

    public void setDateVal(Date dateVal) {
        this.dateVal = dateVal;
    }

    public Integer getOptionalNum() {
        return optionalNum;
    }

    public void setOptionalNum(Integer optionalNum) {
        this.optionalNum = optionalNum;
    }

    public Number getMappedNum() {
        return mappedNum;
    }

    public void setMappedNum(Number mappedNum) {
        this.mappedNum = mappedNum;
    }

    public Integer getPrice() {
        return price;
    }

    public void setPrice(Integer price) {
        this.price = price;
    }

    /**
     * Prefixes the stored value: a comparison bound without this conversion, or with the
     * conversion applied twice, does not match the row.
     */
    @Converter
    public static class PrefixedStringConverter implements AttributeConverter<String, String> {

        public static final String PREFIX = "ZZ";

        @Override
        public String convertToDatabaseColumn(String value) {
            return value == null ? null : PREFIX + value;
        }

        @Override
        public String convertToEntityAttribute(String value) {
            return value == null ? null : value.substring(PREFIX.length());
        }
    }

    /**
     * Truncates the stored value to seconds, on the object it is given: a conversion that does
     * not copy the value modifies the object of the application (issue #2982).
     */
    @Converter
    public static class NormalizingDateConverter implements AttributeConverter<Date, Timestamp> {

        @Override
        public Timestamp convertToDatabaseColumn(Date value) {
            if (value == null) {
                return null;
            }
            value.setTime(value.getTime() / 1000 * 1000);
            return new Timestamp(value.getTime());
        }

        @Override
        public Date convertToEntityAttribute(Timestamp value) {
            return value;
        }
    }

    /**
     * Maps a number to itself plus 100: an explicitly supplied conversion, distinct from the
     * plain integer mapping of another attribute a function argument is wired to by inference
     * (review of PR #2850).
     */
    /**
     * Maps dollars to cents: a parameter bound unchanged matches the row stored for a
     * hundredth of its value, so the conversion of a function argument is visible in
     * which row is returned (review of PR #2850).
     */
    @Converter
    public static class CentsConverter implements AttributeConverter<Integer, Integer> {

        @Override
        public Integer convertToDatabaseColumn(Integer value) {
            return value == null ? null : value * 100;
        }

        @Override
        public Integer convertToEntityAttribute(Integer value) {
            return value == null ? null : value / 100;
        }
    }

    @Converter
    public static class AddHundredConverter implements AttributeConverter<Number, Integer> {

        @Override
        public Integer convertToDatabaseColumn(Number value) {
            return value == null ? null : value.intValue() + 100;
        }

        @Override
        public Number convertToEntityAttribute(Integer value) {
            return value == null ? null : value - 100;
        }
    }
}
