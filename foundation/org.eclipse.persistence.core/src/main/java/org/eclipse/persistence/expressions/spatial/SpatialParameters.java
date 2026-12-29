/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     12/29/2026 - Doug Clarke
//       - #3512: document the parameters and the parameter string,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.expressions.spatial;

import java.io.StringWriter;

/**
 * PUBLIC:
 * A utility class used to set parameters on spatial operators within TopLink's
 * expression framework. This class allows the spatial operator parameters to be
 * passed in directly as a string or to be programmatically configured using the
 * attributes defined and the enum types. Each spatial operator offers different
 * parameter arguments and values. This class does not enforce these rules but
 * instead leaves it to the caller to decide what values they want included.
 * <p>
 * When providing the parameter string through setParams or the constructor none
 * of the other values will be used. Instead, the string as provided will be used.
 * <p>
 * Creating an instance of SpatialParameters without configuring it and passing
 * it into the SpatialExpressionFactory call is equivalent to passing in null.
 * The resulting SQL will pass NULL for the parameters argument to the
 * spatial operator.
 * <p>
 * The setters return this instance, so they can be chained. {@link #getParameterString()}
 * writes the values that are set, separated by spaces, in this order: {@code DISTANCE},
 * {@code MAX_RESOLUTION}, {@code MIN_RESOLUTION}, {@code UNIT}, {@code MASK} (several masks
 * joined with {@code +}) and {@code QUERYTYPE}. For example:
 * {@snippet :
 * new SpatialParameters().setDistance(10).setUnits(Units.M).getParameterString();
 * // "DISTANCE=10 UNIT=M"
 * new SpatialParameters().setMasks(new Mask[] {Mask.TOUCH, Mask.OVERLAPBDYINTERSECT}).getParameterString();
 * // "MASK=TOUCH+OVERLAPBDYINTERSECT"
 * new SpatialParameters("sdo_num_res=5").getParameterString();
 * // "sdo_num_res=5"
 * }
 * Which parameters an operator accepts, and which it requires, is described on each
 * method of {@link SpatialExpressionFactory} and in the Oracle Spatial Developer's Guide.
 * Use {@link #setParams(String)} for parameters that have no setter, such as
 * {@code sdo_num_res} for {@code SDO_NN}.
 *
 * @see SpatialExpressionFactory
 * @since Oracle TopLink 11.1.1.0.0
 */
public class SpatialParameters {
    private String params = null;
    private Number minResolution = null;
    private Number maxResolution = null;
    private Units units = null;
    private Number distance = null;
    private QueryType queryType = null;
    private Mask[] masks = null;

    private static final String UNIT_PARAM = "UNIT=";
    private static final String MAX_RES_PARAM = "MAX_RESOLUTION=";
    private static final String MIN_RES_PARAM = "MIN_RESOLUTION=";
    private static final String DISTANCE_PARAM = "DISTANCE=";
    private static final String QUERYTYPE_PARAM = "QUERYTYPE=";
    private static final String MASK_PARAM = "MASK=";

    public SpatialParameters() {
    }

    public SpatialParameters(String params) {
        setParams(params);
    }

    /**
     * PUBLIC:
     * Set the PARAMS (String) value. If this value is set then no other param
     * values will be used.
     * @return this instance of SpatialParameters
     */
    public SpatialParameters setParams(String params) {
        this.params = params;
        return this;
    }

    public String getParams() {
        return params;
    }

    /**
     * PUBLIC:
     * Set the MIN_RESOLUTION parameter: only geometries with at least one side of their
     * bounding rectangle equal to or greater than this value are considered.
     * @return this instance of SpatialParameters
     */
    public SpatialParameters setMinResolution(Number minResolution) {
        this.minResolution = minResolution;
        return this;
    }

    public Number getMinResolution() {
        return minResolution;
    }

    /**
     * PUBLIC:
     * Set the MAX_RESOLUTION parameter: only geometries with at least one side of their
     * bounding rectangle less than or equal to this value are considered.
     * @return this instance of SpatialParameters
     */
    public SpatialParameters setMaxResolution(Number maxResolution) {
        this.maxResolution = maxResolution;
        return this;
    }

    public Number getMaxResolution() {
        return maxResolution;
    }

    /**
     * PUBLIC:
     * Set the UNIT parameter: the unit of the distance, for {@code SDO_WITHIN_DISTANCE} and
     * {@code SDO_NN}. It needs geometries with a georeferenced coordinate system (SRID); for
     * geometries without one, Oracle Database rejects it ({@code ORA-13293}, or
     * {@code ORA-13207} when the column has a spatial index).
     * @param units a value from the SpatialParameters.Units enum
     * @return this instance of SpatialParameters
     */
    public SpatialParameters setUnits(SpatialParameters.Units units) {
        this.units = units;
        return this;
    }

    public SpatialParameters.Units getUnits() {
        return units;
    }

    /**
     * PUBLIC:
     * Set the DISTANCE parameter, required by {@code SDO_WITHIN_DISTANCE}. It is in the units
     * of the coordinate system of the geometries, or in the {@link #setUnits(Units) unit} set.
     * @return this instance of SpatialParameters
     */
    public SpatialParameters setDistance(Number distance) {
        this.distance = distance;
        return this;
    }

    public Number getDistance() {
        return distance;
    }

    /**
     * PUBLIC:
     * Set the QUERYTYPE parameter. For {@code SDO_WITHIN_DISTANCE}, {@link QueryType#FILTER}
     * does only the primary filter, which compares the approximations in the spatial index
     * and can return geometries that are not within the distance. {@code WINDOW} and
     * {@code JOIN} are for {@code SDO_RELATE} and {@code SDO_FILTER} on older Oracle Database
     * releases, which needed them.
     * @param queryType a value from the SpatialParameters.QueryType enum
     * @return this instance of SpatialParameters
     */
    public SpatialParameters setQueryType(QueryType queryType) {
        this.queryType = queryType;
        return this;
    }

    public SpatialParameters.QueryType getQueryType() {
        return queryType;
    }

    /**
     * PUBLIC:
     * Set the MASK parameter, required by {@code SDO_RELATE}, to several relationships.
     * A geometry matches if it has any of them. They are written joined with {@code +},
     * for example {@code MASK=INSIDE+COVEREDBY}.
     * @param masks an array of values from the SpatialParameters.Mask enum
     * @return this instance of SpatialParameters
     */
    public SpatialParameters setMasks(Mask[] masks) {
        this.masks = masks;
        return this;
    }

    /**
     * PUBLIC:
     * Set the MASK parameter, required by {@code SDO_RELATE}, to one relationship.
     * @param mask a value from the SpatialParameters.Mask enum
     * @return this instance of SpatialParameters
     */
    public SpatialParameters setMask(Mask mask) {
        this.masks = new Mask[] { mask };
        return this;
    }

    public Mask[] getMasks() {
        return masks;
    }

    /**
     * PUBLIC:
     * build a String describing this set of parameters that can be used in conjunction with an Oracle Spatial function
     * @return the string set with {@link #setParams(String)} if there is one, otherwise the
     *         values that are set, or {@code null} if none is set
     */
    public String getParameterString() {
        if (getParams() != null) {
            return getParams();
        }

        StringWriter writer = new StringWriter();
        boolean hasParams = false;

        hasParams = writeParam(writer, DISTANCE_PARAM, getDistance(), hasParams);
        hasParams = writeParam(writer, MAX_RES_PARAM, getMaxResolution(), hasParams);
        hasParams = writeParam(writer, MIN_RES_PARAM, getMinResolution(), hasParams);
        hasParams = writeParam(writer, UNIT_PARAM, getUnits(), hasParams);
        hasParams = writeParam(writer, MASK_PARAM, getMasks(), hasParams);
        hasParams = writeParam(writer, QUERYTYPE_PARAM, getQueryType(), hasParams);

        return hasParams ? writer.toString() : null;
    }


    /**
     * INTERNAL:
     * Write the parameter onto the StringWriter being used to construct the
     * params string. Only write something if there is a value and return
     * true indicating if a parameter is written.
     */
    private boolean writeParam(StringWriter writer, String paramName, Object paramValue, boolean hasParams) {
        if (paramValue != null) {
            if (hasParams) {
                writer.write(" ");
            }
            if (paramValue.getClass().isArray()) {
                Object[] values = (Object[])paramValue;

                if (values.length == 0) {
                    return false;
                }
                writer.write(paramName);
                writer.write(values[0].toString());
                for (int index = 1; index < values.length; index++) {
                    writer.write("+");
                    writer.write(values[index].toString());
                }

            } else {
                writer.write(paramName);
                writer.write(paramValue.toString());
            }
            return true;
        }
        return hasParams;
    }


    /**
     * Distance units for the {@code UNIT} parameter.
     */
    public enum Units {
        M, // Meter
        KM, // Kilometer
        CM, //Centimeter
        MM, // Millimeter
        MILE, // Mile
        NAUT_MILE, // Nautical Mile
        FOOT, // Foot
        INCH // Inch
    }

    /**
     * Values for the {@code QUERYTYPE} parameter.
     */
    public enum QueryType {
        WINDOW,
        JOIN,
        FILTER
    }

    /**
     * Topological relationships for the {@code MASK} parameter of {@code SDO_RELATE}.
     * {@code ANYINTERACT} matches geometries that are not disjoint.
     */
    public enum Mask {
        TOUCH,
        OVERLAPBDYDISJOINT,
        OVERLAPBDYINTERSECT,
        EQUAL,
        INSIDE,
        COVEREDBY,
        CONTAINS,
        COVERS,
        ANYINTERACT,
        ON
    }
}
