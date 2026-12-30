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
//       - #3512: document each operator, its parameters and requirements,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.expressions.spatial;

import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.internal.expressions.FunctionExpression;

import java.util.ArrayList;
import java.util.List;

import static org.eclipse.persistence.expressions.ExpressionOperator.SDO_FILTER;
import static org.eclipse.persistence.expressions.ExpressionOperator.SDO_NN;
import static org.eclipse.persistence.expressions.ExpressionOperator.SDO_RELATE;
import static org.eclipse.persistence.expressions.ExpressionOperator.SDO_WITHIN_DISTANCE;

/**
 * This class is used to construct expressions that use Oracle Spatial operators
 * ({@code SDO_RELATE}, {@code SDO_WITHIN_DISTANCE}, {@code SDO_FILTER} and {@code SDO_NN})
 * on {@code MDSYS.SDO_GEOMETRY} columns.
 * <p>
 * Each method takes an expression for the geometry attribute, the geometry to compare it
 * with, and the operator's parameters, and returns a condition for a query. The geometry
 * is an {@code oracle.spatial.geometry.JGeometry}, which EclipseLink binds as a parameter, or
 * an expression for another geometry attribute. The parameters are a
 * {@link SpatialParameters}, which builds the operator's parameter string, or {@code null}.
 * EclipseLink generates the operator compared with {@code 'TRUE'}, and binds the geometry,
 * the parameter string and {@code 'TRUE'}, for example:
 * {@snippet lang="sql" :
 * SELECT ID, GEOMETRY FROM SHAPE WHERE (MDSYS.SDO_RELATE(GEOMETRY, ?, ?) = ?)
 * }
 * <p>
 * The operators need:
 * <ul>
 * <li>an Oracle Database platform from the {@code org.eclipse.persistence.oracle} module,
 * {@code Oracle9Platform} or later, such as {@code Oracle23Platform}. The core
 * {@code OraclePlatform} doesn't define them.
 * <li>the attribute mapped as a {@code JGeometry}, with
 * {@code org.eclipse.persistence.platform.database.oracle.converters.JGeometryConverter}
 * and the Oracle Spatial Java library ({@code com.oracle.database.spatial:sdoapi}) on the
 * class path. In JPA, declare the converter and also apply it with the EclipseLink
 * {@code @Convert} annotation. With {@code @StructConverter} alone, the attribute gets the
 * default serialized-object conversion, and reading a {@code JGeometry} fails:
 * {@snippet :
 * @StructConverter(name = "JGeometry", converter = "JGEOMETRY")
 * @org.eclipse.persistence.annotations.Convert("JGeometry")
 * private JGeometry geometry;
 * }
 * <li>for {@code SDO_NN}, a spatial index on the column. The other operators work without
 * one on Oracle Database 23ai, but are much faster with one.
 * </ul>
 * For example, with the native API or in JPA through
 * {@code JpaEntityManager.createQuery(DatabaseQuery)}:
 * {@snippet :
 * JGeometry window = JGeometry.createLinearPolygon(
 *         new double[] {-1, -1, 7, -1, 7, 2, -1, 2, -1, -1}, 2, 0);
 *
 * ReadAllQuery query = new ReadAllQuery(Shape.class);
 * ExpressionBuilder shape = query.getExpressionBuilder();
 * SpatialParameters parameters = new SpatialParameters().setMask(SpatialParameters.Mask.ANYINTERACT);
 * query.setSelectionCriteria(
 *         SpatialExpressionFactory.relate(shape.get("geometry"), window, parameters));
 * List<Shape> shapes = (List<Shape>) session.executeQuery(query);
 * }
 * In JPQL, call the operators with {@code FUNCTION}, for example
 * {@code WHERE FUNCTION('MDSYS.SDO_RELATE', s.geometry, :window, :params) = 'TRUE'}.
 * <p>
 * For what each operator and parameter does, see the Oracle Spatial Developer's Guide.
 *
 * @see SpatialParameters
 * @since Oracle TopLink 11.1.1.0.0
 */
public final class SpatialExpressionFactory {

    private SpatialExpressionFactory() {
        // no instance please
    }

    /**
     * PUBLIC:
     * Return an Expression for the MDSYS.SDO_WITHIN_DISTANCE Spatial Operator on the Oracle Database.
     * The condition is true for the geometries within the given distance of {@code geom2}.
     * Use of this expression requires the Java spatial classes.
     * <p>
     * The parameters must include {@code DISTANCE}, and can include {@code UNIT},
     * {@code MIN_RESOLUTION}, {@code MAX_RESOLUTION} and {@code QUERYTYPE}. The distance is in
     * the units of the coordinate system of the geometries, unless {@code UNIT} is given.
     * {@code UNIT} needs geometries with a georeferenced coordinate system (SRID); for
     * geometries without one, Oracle Database rejects it ({@code ORA-13293}, or
     * {@code ORA-13207} when the column has a spatial index).
     * {@snippet :
     * SpatialParameters parameters = new SpatialParameters().setDistance(10);
     * Expression selectCriteria = SpatialExpressionFactory.withinDistance(
     *         builder.get("geometry"), point, parameters);
     * // MDSYS.SDO_WITHIN_DISTANCE(GEOMETRY, ?, ?) = ?, with 'DISTANCE=10' bound
     * }
     *
     * @param geom1 an Expression representing a JGeometryObject
     * @param geom2 a JGeometryObject or an Expression representing a JGeometryObject
     * @param params a SpatialParameters object configured with the parameters to the call
     * @return a TopLink Expression
     */
    public static Expression withinDistance(Expression geom1, Object geom2, SpatialParameters params) {
        String stringParameters = params == null ? null : params.getParameterString();
        return getSpatialExpression(SDO_WITHIN_DISTANCE, geom1, geom2, stringParameters);
    }

    /**
     * PUBLIC:
     * Return an Expression for the MDSYS.SDO_RELATE Spatial Operator on the Oracle Database.
     * The condition is true for the geometries that have the topological relationship given
     * by the {@code MASK} parameter with {@code geom2}.
     * Use of this operator requires the Java spatial classes.
     * <p>
     * The parameters must include {@code MASK}: one {@link SpatialParameters.Mask} value, or
     * several joined with {@code +} (any of them matches), set with
     * {@link SpatialParameters#setMask(SpatialParameters.Mask)} or
     * {@link SpatialParameters#setMasks(SpatialParameters.Mask[])}. Without it, Oracle Database
     * rejects the query ({@code ORA-20000: Invalid MASK}).
     * {@snippet :
     * SpatialParameters parameters = new SpatialParameters()
     *         .setMasks(new Mask[] {Mask.INSIDE, Mask.COVEREDBY});
     * Expression selectCriteria = SpatialExpressionFactory.relate(
     *         builder.get("geometry"), window, parameters);
     * // MDSYS.SDO_RELATE(GEOMETRY, ?, ?) = ?, with 'MASK=INSIDE+COVEREDBY' bound
     * }
     *
     * @param geom1 an Expression representing a JGeometryObject
     * @param geom2 a JGeometryObject or an Expression representing a JGeometryObject
     * @param params a SpatialParameters object configured with the parameters to the call
     * @return a TopLink Expression
     */
    public static Expression relate(Expression geom1, Object geom2, SpatialParameters params) {
        String stringParameters = params == null ? null : params.getParameterString();
        return getSpatialExpression(SDO_RELATE, geom1, geom2, stringParameters);
    }

    /**
     * PUBLIC:
     * Return an Expression for the MDSYS.SDO_FILTER Spatial Operator on the Oracle Database.
     * The condition is true for the geometries whose approximations (bounding rectangles in
     * the spatial index) interact with {@code geom2}. It is a fast first filter: it can
     * return geometries that don't actually interact; use {@link #relate} with
     * {@link SpatialParameters.Mask#ANYINTERACT} for an exact result.
     * Use of this operator requires the Java spatial classes.
     * <p>
     * The parameters are optional ({@code null} is allowed) and can include
     * {@code MIN_RESOLUTION}, {@code MAX_RESOLUTION} and {@code QUERYTYPE}.
     * {@snippet :
     * Expression selectCriteria = SpatialExpressionFactory.filter(
     *         builder.get("geometry"), window, null);
     * // MDSYS.SDO_FILTER(GEOMETRY, ?, ?) = ?, with NULL bound for the parameters
     * }
     *
     * @param geom1 an Expression representing a JGeometryObject
     * @param geom2 a JGeometryObject or an Expression representing a JGeometryObject
     * @param params a SpatialParameters object configured with the parameters to the call
     * @return a TopLink Expression
     */
    public static Expression filter(Expression geom1, Object geom2, SpatialParameters params) {
        String stringParameters = params == null ? null : params.getParameterString();
        return getSpatialExpression(SDO_FILTER, geom1, geom2, stringParameters);
    }

    /**
     * PUBLIC:
     * Return an Expression for the MDSYS.SDO_NN Spatial Operator on the Oracle Database.
     * The condition is true for the geometries nearest to {@code geom2}.
     * Use of this operator requires the Java spatial classes.
     * <p>
     * {@code SDO_NN} always needs a spatial index on the column; without one, Oracle Database
     * rejects the query ({@code ORA-13249}). The parameters can include {@code sdo_num_res}
     * (how many geometries to return), {@code DISTANCE} and {@code UNIT}. There is no
     * {@link SpatialParameters} method for {@code sdo_num_res}, so pass the parameter string
     * with {@link SpatialParameters#setParams(String)}. Without {@code sdo_num_res}, the
     * query should limit the rows, for example with {@code setMaxRows}.
     * {@snippet :
     * SpatialParameters parameters = new SpatialParameters("sdo_num_res=2");
     * Expression selectCriteria = SpatialExpressionFactory.nearestNeighbor(
     *         builder.get("geometry"), point, parameters);
     * // MDSYS.SDO_NN(GEOMETRY, ?, ?) = ?, with 'sdo_num_res=2' bound
     * }
     *
     * @param geom1 an Expression representing a JGeometryObject
     * @param geom2 a JGeometryObject or an Expression representing a JGeometryObject
     * @param params a SpatialParameters object configured with the parameters to the call
     * @return a TopLink Expression
     */
    public static Expression nearestNeighbor(Expression geom1, Object geom2, SpatialParameters params) {
        String stringParameters = params == null ? null : params.getParameterString();
        return getSpatialExpression(SDO_NN, geom1, geom2, stringParameters);
    }

    /**
     * INTERNAL:
     * A utility method to build a SpatialExpression
     *
     * @param operator the ordinal of the operator
     */
    public static Expression getSpatialExpression(int operator, Expression geom1, Object geom2, String params) {
        List<Object> vParameters = new ArrayList<>(2);
        vParameters.add(geom2);
        //Bug 5885276, the empty string either like " " or "" needs to be substituted
        //by null prior to passing to Geometry call.
        if (params==null || params.trim().isEmpty()){
            vParameters.add(null);
        }else{
            vParameters.add(params);
        }
        ExpressionOperator anOperator = geom1.getOperator(operator);
        FunctionExpression expression = new FunctionExpression();
        expression.create(geom1, vParameters, anOperator);
        return expression.equal("TRUE");
    }
}
