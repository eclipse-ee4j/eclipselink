/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.internal.jpa.jpql;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.jpa.jpql.ExpressionTools;
import org.eclipse.persistence.jpa.jpql.parser.AbsExpression;
import org.eclipse.persistence.jpa.jpql.parser.AbstractFromClause;
import org.eclipse.persistence.jpa.jpql.parser.AbstractPathExpression;
import org.eclipse.persistence.jpa.jpql.parser.AbstractSchemaName;
import org.eclipse.persistence.jpa.jpql.parser.AbstractSelectClause;
import org.eclipse.persistence.jpa.jpql.parser.AbstractSelectStatement;
import org.eclipse.persistence.jpa.jpql.parser.ArithmeticExpression;
import org.eclipse.persistence.jpa.jpql.parser.ArithmeticFactor;
import org.eclipse.persistence.jpa.jpql.parser.AvgFunction;
import org.eclipse.persistence.jpa.jpql.parser.CaseExpression;
import org.eclipse.persistence.jpa.jpql.parser.CastExpression;
import org.eclipse.persistence.jpa.jpql.parser.CoalesceExpression;
import org.eclipse.persistence.jpa.jpql.parser.CollectionExpression;
import org.eclipse.persistence.jpa.jpql.parser.CollectionMemberDeclaration;
import org.eclipse.persistence.jpa.jpql.parser.ConcatExpression;
import org.eclipse.persistence.jpa.jpql.parser.ConcatPipesExpression;
import org.eclipse.persistence.jpa.jpql.parser.ConstructorExpression;
import org.eclipse.persistence.jpa.jpql.parser.CountFunction;
import org.eclipse.persistence.jpa.jpql.parser.DateTime;
import org.eclipse.persistence.jpa.jpql.parser.DeleteStatement;
import org.eclipse.persistence.jpa.jpql.parser.Expression;
import org.eclipse.persistence.jpa.jpql.parser.ExtractExpression;
import org.eclipse.persistence.jpa.jpql.parser.IdExpression;
import org.eclipse.persistence.jpa.jpql.parser.IdentificationVariable;
import org.eclipse.persistence.jpa.jpql.parser.IdentificationVariableDeclaration;
import org.eclipse.persistence.jpa.jpql.parser.IndexExpression;
import org.eclipse.persistence.jpa.jpql.parser.InputParameter;
import org.eclipse.persistence.jpa.jpql.parser.JPQLExpression;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar;
import org.eclipse.persistence.jpa.jpql.parser.Join;
import org.eclipse.persistence.jpa.jpql.parser.KeyExpression;
import org.eclipse.persistence.jpa.jpql.parser.KeywordExpression;
import org.eclipse.persistence.jpa.jpql.parser.LeftExpression;
import org.eclipse.persistence.jpa.jpql.parser.LengthExpression;
import org.eclipse.persistence.jpa.jpql.parser.LocateExpression;
import org.eclipse.persistence.jpa.jpql.parser.LowerExpression;
import org.eclipse.persistence.jpa.jpql.parser.MathDoubleExpression;
import org.eclipse.persistence.jpa.jpql.parser.MathSingleExpression;
import org.eclipse.persistence.jpa.jpql.parser.MaxFunction;
import org.eclipse.persistence.jpa.jpql.parser.MinFunction;
import org.eclipse.persistence.jpa.jpql.parser.ModExpression;
import org.eclipse.persistence.jpa.jpql.parser.NullExpression;
import org.eclipse.persistence.jpa.jpql.parser.NullIfExpression;
import org.eclipse.persistence.jpa.jpql.parser.NumericLiteral;
import org.eclipse.persistence.jpa.jpql.parser.ObjectExpression;
import org.eclipse.persistence.jpa.jpql.parser.RangeVariableDeclaration;
import org.eclipse.persistence.jpa.jpql.parser.ReplaceExpression;
import org.eclipse.persistence.jpa.jpql.parser.ResultVariable;
import org.eclipse.persistence.jpa.jpql.parser.RightExpression;
import org.eclipse.persistence.jpa.jpql.parser.SelectStatement;
import org.eclipse.persistence.jpa.jpql.parser.SimpleSelectStatement;
import org.eclipse.persistence.jpa.jpql.parser.SizeExpression;
import org.eclipse.persistence.jpa.jpql.parser.SqrtExpression;
import org.eclipse.persistence.jpa.jpql.parser.StringLiteral;
import org.eclipse.persistence.jpa.jpql.parser.SubExpression;
import org.eclipse.persistence.jpa.jpql.parser.SubstringExpression;
import org.eclipse.persistence.jpa.jpql.parser.SumFunction;
import org.eclipse.persistence.jpa.jpql.parser.TreatExpression;
import org.eclipse.persistence.jpa.jpql.parser.TrimExpression;
import org.eclipse.persistence.jpa.jpql.parser.TypeExpression;
import org.eclipse.persistence.jpa.jpql.parser.UnionClause;
import org.eclipse.persistence.jpa.jpql.parser.UpdateStatement;
import org.eclipse.persistence.jpa.jpql.parser.UpperExpression;
import org.eclipse.persistence.jpa.jpql.parser.ValueExpression;
import org.eclipse.persistence.jpa.jpql.parser.VersionExpression;
import org.eclipse.persistence.jpa.jpql.parser.WhenClause;
import org.eclipse.persistence.queries.JPQLTypeModel;

/**
 * This resolver finds the type of the results of a JPQL query with the names of the classes and attributes a
 * {@link JPQLTypeModel} knows. Unlike {@link TypeResolver} it needs neither a session nor the classes.
 * <p>
 * The types are the ones {@link ReportItemBuilder} declares for the selected items. The type of a literal number or
 * boolean, of a subquery and of a database function depends on the database, so it is not known.
 *
 * @see ReportItemBuilder
 */
final class ResultTypeResolver {

    /**
     * The name of the variable of a declaration which has none.
     */
    private static final String THIS = "this";

    /**
     * The classes and attributes of the persistence unit.
     */
    private final JPQLTypeModel model;

    /**
     * What the identification variables of the <b>FROM</b> clause stand for, by their names in lower case.
     */
    private final Map<String, Variable> variables = new HashMap<>();

    private ResultTypeResolver(JPQLTypeModel model) {
        this.model = model;
    }

    /**
     * Returns the type of the results of the given query.
     *
     * @param query The JPQL query
     * @param grammar The grammar used to parse the query
     * @param model The classes and attributes of the persistence unit
     * @return The name of the class, <code>void</code> if the query has no results, or <code>null</code> if the type
     * is not known
     */
    static String resolve(CharSequence query, JPQLGrammar grammar, JPQLTypeModel model) {
        Expression statement = new JPQLExpression(query, grammar, true).getQueryStatement();
        if (statement instanceof UpdateStatement || statement instanceof DeleteStatement) {
            return void.class.getName();
        }
        if (!(statement instanceof SelectStatement select)) {
            return null;
        }
        String type = resolve(select, model);
        if (type != null && select.hasUnionClauses()) {
            for (UnionClause union : unionClauses(select.getUnionClauses())) {
                if (!(union.getQuery() instanceof AbstractSelectStatement other) || !type.equals(resolve(other, model))) {
                    return null;
                }
            }
        }
        return type;
    }

    private static String resolve(AbstractSelectStatement statement, JPQLTypeModel model) {
        if (!(statement.getFromClause() instanceof AbstractFromClause from)) {
            return null;
        }
        if (!(statement.getSelectClause() instanceof AbstractSelectClause select)) {
            return rootEntity(from.getDeclaration(), model);
        }
        if (select.getSelectExpression() instanceof CollectionExpression) {
            return Object[].class.getCanonicalName();
        }
        ResultTypeResolver resolver = new ResultTypeResolver(model);
        resolver.declare(from.getDeclaration());
        String type = resolver.itemType(select.getSelectExpression());
        return resolver.isKnown(type) ? type : null;
    }

    /**
     * Returns the entity which a query without a <b>SELECT</b> clause selects.
     */
    private static String rootEntity(Expression declaration, JPQLTypeModel model) {
        if (declaration instanceof IdentificationVariableDeclaration identification && !identification.hasJoins()
                && identification.getRangeVariableDeclaration() instanceof RangeVariableDeclaration range
                && range.getRootObject() instanceof AbstractSchemaName name) {
            return model.getEntityClassName(name.toActualText());
        }
        return null;
    }

    private static List<UnionClause> unionClauses(Expression expression) {
        List<UnionClause> clauses = new ArrayList<>();
        if (expression instanceof UnionClause union) {
            clauses.add(union);
        } else if (expression instanceof CollectionExpression collection) {
            for (Expression child : collection.children()) {
                clauses.add((UnionClause) child);
            }
        }
        return clauses;
    }

    /**
     * Adds the identification variables of a declaration of the <b>FROM</b> clause.
     */
    private void declare(Expression declaration) {
        if (declaration instanceof CollectionExpression list) {
            for (Expression child : list.children()) {
                declare(child);
            }
        } else if (declaration instanceof IdentificationVariableDeclaration identification) {
            if (identification.getRangeVariableDeclaration() instanceof RangeVariableDeclaration range) {
                Variable variable = resolve(range.getRootObject());
                if (range.hasIdentificationVariable()) {
                    declare(range.getIdentificationVariable(), variable);
                } else {
                    variables.put(THIS, variable);
                }
            }
            declare(identification.getJoins());
        } else if (declaration instanceof Join join) {
            declare(join.getIdentificationVariable(), resolve(join.getJoinAssociationPath()));
        } else if (declaration instanceof CollectionMemberDeclaration member) {
            declare(member.getIdentificationVariable(), resolve(member.getCollectionValuedPathExpression()));
        }
    }

    private void declare(Expression name, Variable variable) {
        if (name instanceof IdentificationVariable identification) {
            variables.put(identification.getVariableName().toLowerCase(Locale.ROOT), variable);
        }
    }

    private Variable entity(String entityName) {
        String className = model.getEntityClassName(entityName);
        return className == null ? null : new Variable(className, null);
    }

    /**
     * Returns what an identification variable or a path stands for. A collection stands for its elements.
     *
     * @return The variable or attribute, or <code>null</code> if it is not known
     */
    private Variable resolve(Expression expression) {
        if (expression instanceof IdentificationVariable identification) {
            return resolve(identification);
        }
        if (expression instanceof AbstractSchemaName name) {
            // A join can name an entity instead of a path.
            return entity(name.toActualText());
        }
        if (expression instanceof AbstractPathExpression path) {
            Variable variable = resolve(path.getIdentificationVariable());
            for (int i = 1; i < path.pathSize(); i++) {
                variable = attribute(variable, path.getPath(i));
            }
            return variable;
        }
        if (expression instanceof ObjectExpression object) {
            return resolve(object.getExpression());
        }
        if (expression instanceof ValueExpression value) {
            return resolve(value.getExpression());
        }
        if (expression instanceof KeyExpression key) {
            Variable variable = resolve(key.getExpression());
            return variable == null || variable.keyType() == null ? null : new Variable(variable.keyType(), null);
        }
        if (expression instanceof IdExpression id) {
            Variable variable = resolve(id.getExpression());
            return variable == null ? null : variable(model.getIdAttribute(variable.type()));
        }
        if (expression instanceof VersionExpression version) {
            Variable variable = resolve(version.getExpression());
            return variable == null ? null : variable(model.getVersionAttribute(variable.type()));
        }
        if (expression instanceof TreatExpression treat && treat.getEntityType() != null) {
            return entity(treat.getEntityType().toActualText());
        }
        return null;
    }

    private Variable resolve(IdentificationVariable identification) {
        // The name of the variable is in upper case, but the names of attributes and entities are case-sensitive.
        String name = identification.toActualText();
        Variable variable = variables.get(name.toLowerCase(Locale.ROOT));
        if (variable == null) {
            // It is an attribute of the entity without a variable, or an entity.
            variable = attribute(variables.get(THIS), name);
        }
        return variable == null ? entity(name) : variable;
    }

    private Variable attribute(Variable owner, String name) {
        return owner == null ? null : variable(model.getAttribute(owner.type(), name));
    }

    private static Variable variable(JPQLTypeModel.Attribute attribute) {
        if (attribute == null) {
            return null;
        }
        List<String> arguments = attribute.typeArguments();
        return switch (arguments.size()) {
            case 0 -> new Variable(attribute.type(), null);
            case 1 -> new Variable(arguments.get(0), null);
            default -> new Variable(arguments.get(1), arguments.get(0));
        };
    }

    /**
     * Returns the type of a selected item.
     */
    private String itemType(Expression expression) {
        if (expression instanceof ResultVariable variable) {
            return itemType(variable.getSelectExpression());
        }
        if (expression instanceof SubExpression subExpression) {
            // Only parentheses, the type of a subquery is not declared.
            return subExpression.getExpression() instanceof SimpleSelectStatement ? null : itemType(subExpression.getExpression());
        }
        if (expression instanceof ConstructorExpression constructor) {
            return constructor.getClassName();
        }
        if (expression instanceof TypeExpression) {
            return Class.class.getName();
        }
        if (expression instanceof NumericLiteral || expression instanceof KeywordExpression
                || expression instanceof DateTime dateTime && dateTime.isJDBCDate()) {
            // The value is the one the database returns.
            return null;
        }
        Variable variable = resolve(expression);
        return variable == null ? scalarType(expression).resultType() : box(variable.type());
    }

    /**
     * Returns the type of a scalar expression, which can be an operand of another one.
     *
     * @see ReportItemBuilder
     */
    private ScalarType scalarType(Expression expression) {
        if (expression instanceof NullExpression || expression instanceof InputParameter
                || expression instanceof KeywordExpression keyword && KeywordExpression.NULL.equals(keyword.getText())) {
            // Null and parameters do not change the type of another operand.
            return new ScalarType(null, false, false);
        }
        if (expression instanceof CaseExpression conditional) {
            List<ScalarType> operands = new ArrayList<>();
            addConditionalOperands(conditional.getWhenClauses(), operands);
            operands.add(scalarType(conditional.getElseExpression()));
            return conditionalType(operands);
        }
        if (expression instanceof WhenClause clause) {
            return scalarType(clause.getThenExpression());
        }
        if (expression instanceof CoalesceExpression coalesce) {
            return scalarType(coalesce.getExpression());
        }
        if (expression instanceof CollectionExpression collection) {
            List<ScalarType> operands = new ArrayList<>();
            addConditionalOperands(collection, operands);
            return conditionalType(operands);
        }
        if (expression instanceof NullIfExpression nullIf) {
            ScalarType first = scalarType(nullIf.getFirstExpression());
            ScalarType second = scalarType(nullIf.getSecondExpression());
            return numericType(first.type()) != null && numericType(second.type()) != null
                    ? conditionalType(List.of(first, second)) : first;
        }
        if (expression instanceof AbsExpression abs) {
            return scalarType(abs.getExpression());
        }
        if (expression instanceof MathSingleExpression.Ceiling ceiling) {
            return scalarType(ceiling.getExpression());
        }
        if (expression instanceof MathSingleExpression.Floor floor) {
            return scalarType(floor.getExpression());
        }
        if (expression instanceof MathDoubleExpression.Round round) {
            return scalarType(round.getFirstExpression());
        }
        if (expression instanceof MinFunction minimum) {
            return scalarType(minimum.getExpression());
        }
        if (expression instanceof MaxFunction maximum) {
            return scalarType(maximum.getExpression());
        }
        if (expression instanceof SumFunction sum) {
            ScalarType operand = scalarType(sum.getExpression());
            return new ScalarType(sumType(operand.type()), operand.unresolved(), operand.incompatible());
        }
        if (expression instanceof ArithmeticExpression arithmetic) {
            return arithmeticType(scalarType(arithmetic.getLeftExpression()), scalarType(arithmetic.getRightExpression()));
        }
        if (expression instanceof ArithmeticFactor factor) {
            return scalarType(factor.getExpression());
        }
        if (expression instanceof SubExpression subExpression) {
            return scalarType(subExpression.getExpression());
        }
        Variable variable = resolve(expression);
        if (variable != null) {
            return new ScalarType(box(variable.type()), false, false);
        }
        Class<?> type = declaredType(expression);
        return new ScalarType(type == null ? null : type.getName(), type == null, false);
    }

    private void addConditionalOperands(Expression expression, List<ScalarType> operands) {
        if (expression instanceof CollectionExpression collection) {
            for (Expression child : collection.children()) {
                operands.add(scalarType(child));
            }
        } else {
            operands.add(scalarType(expression));
        }
    }

    /**
     * Returns the type of a literal or function which does not depend on the operands.
     *
     * @return The type, or <code>null</code> if it is not known
     */
    private static Class<?> declaredType(Expression expression) {
        if (expression instanceof CountFunction) {
            return Long.class;
        }
        if (expression instanceof AvgFunction || expression instanceof SqrtExpression
                || expression instanceof MathDoubleExpression.Power || expression instanceof MathSingleExpression.Exp
                || expression instanceof MathSingleExpression.Ln) {
            return Double.class;
        }
        if (expression instanceof SizeExpression || expression instanceof LengthExpression
                || expression instanceof LocateExpression || expression instanceof IndexExpression
                || expression instanceof ModExpression || expression instanceof MathSingleExpression.Sign) {
            return Integer.class;
        }
        if (expression instanceof StringLiteral || expression instanceof ConcatExpression
                || expression instanceof ConcatPipesExpression || expression instanceof UpperExpression
                || expression instanceof LowerExpression || expression instanceof SubstringExpression
                || expression instanceof TrimExpression || expression instanceof LeftExpression
                || expression instanceof RightExpression || expression instanceof ReplaceExpression) {
            return String.class;
        }
        if (expression instanceof KeywordExpression) {
            // TRUE or FALSE, as NULL is no operand with a type.
            return Boolean.class;
        }
        if (expression instanceof NumericLiteral literal) {
            return literalType(literal.getText());
        }
        if (expression instanceof DateTime dateTime) {
            return dateTimeType(dateTime);
        }
        if (expression instanceof ExtractExpression extract) {
            return switch (extract.getDatePart().toUpperCase(Locale.ROOT)) {
                case "YEAR", "QUARTER", "MONTH", "WEEK", "DAY", "HOUR", "MINUTE" -> Integer.class;
                case "SECOND" -> Double.class;
                case "DATE" -> LocalDate.class;
                case "TIME" -> LocalTime.class;
                default -> null;
            };
        }
        if (expression instanceof CastExpression cast) {
            return switch (cast.getDatabaseType().toParsedText().toUpperCase(Locale.ROOT)) {
                case "STRING" -> String.class;
                case "INTEGER" -> Integer.class;
                case "LONG" -> Long.class;
                case "FLOAT" -> Float.class;
                case "DOUBLE" -> Double.class;
                default -> null;
            };
        }
        return null;
    }

    private static Class<?> dateTimeType(DateTime dateTime) {
        if (dateTime.isCurrentDate()) {
            return Date.class;
        }
        if (dateTime.isCurrentTime()) {
            return Time.class;
        }
        return dateTime.isCurrentTimestamp() ? Timestamp.class : null;
    }

    private static Class<?> literalType(String text) {
        if (ExpressionTools.BIG_INTEGER_REGEXP.matcher(text).matches()) {
            return BigInteger.class;
        }
        if (ExpressionTools.BIG_DECIMAL_REGEXP.matcher(text).matches()) {
            return BigDecimal.class;
        }
        if (ExpressionTools.LONG_REGEXP.matcher(text).matches() || ExpressionTools.INTEGER_REGEXP.matcher(text).matches()) {
            if (text.endsWith("L") || text.endsWith("l")) {
                return Long.class;
            }
            try {
                return Long.parseLong(text) <= Integer.MAX_VALUE ? Integer.class : Long.class;
            } catch (NumberFormatException e) {
                // It does not fit into a long.
                return null;
            }
        }
        if (ExpressionTools.FLOAT_REGEXP.matcher(text).matches()) {
            return Float.class;
        }
        return ExpressionTools.DOUBLE_REGEXP.matcher(text).matches() ? Double.class : null;
    }

    private static ScalarType arithmeticType(ScalarType left, ScalarType right) {
        Class<?> first = numericType(left.type());
        Class<?> second = numericType(right.type());
        boolean incompatible = left.incompatible() || right.incompatible()
                || left.type() != null && first == null
                || right.type() != null && second == null;
        Class<?> promoted = first == null ? second : first;
        if (first != null && second != null && NumericTypeComparator.instance().compare(first, second) > 0) {
            promoted = second;
        }
        return new ScalarType(promoted == null ? null : promoted.getName(), left.unresolved() || right.unresolved(), incompatible);
    }

    private static ScalarType conditionalType(List<ScalarType> operands) {
        String known = null;
        boolean unresolved = false;
        boolean incompatible = false;
        boolean conflict = false;
        boolean declaredObject = false;
        for (ScalarType operand : operands) {
            unresolved |= operand.unresolved();
            incompatible |= operand.incompatible();
            String next = operand.type();
            declaredObject |= Object.class.getName().equals(next) && !operand.incompatible();
            if (next == null || next.equals(Object.class.getName())) {
                continue;
            }
            Class<?> numeric = numericType(next);
            if (known == null) {
                known = numeric == null ? next : numeric.getName();
            } else if (numericType(known) != null && numeric != null) {
                if (NumericTypeComparator.instance().compare(numericType(known), numeric) > 0) {
                    known = numeric.getName();
                }
            } else if (!known.equals(next)) {
                conflict = true;
            }
        }
        // An operand of the type Object supplies that type, conflicting operands do not.
        return new ScalarType(declaredObject ? Object.class.getName() : known, unresolved,
                incompatible || conflict && !declaredObject);
    }

    /**
     * Returns the type a number has in a calculation.
     *
     * @return The type, or <code>null</code> if the given one is not numeric
     */
    private static Class<?> numericType(String type) {
        return type == null ? null : switch (type) {
            case "java.lang.Byte", "java.lang.Short", "java.lang.Integer" -> Integer.class;
            case "java.lang.Long" -> Long.class;
            case "java.lang.Float" -> Float.class;
            case "java.lang.Double" -> Double.class;
            case "java.math.BigInteger" -> BigInteger.class;
            case "java.math.BigDecimal" -> BigDecimal.class;
            default -> null;
        };
    }

    /**
     * Returns the type of the sum of values of the given type.
     */
    private static String sumType(String type) {
        return type == null ? null : switch (type) {
            case "java.lang.Byte", "java.lang.Short", "java.lang.Integer", "java.lang.Long", "java.lang.Character" -> Long.class.getName();
            case "java.lang.Float", "java.lang.Double" -> Double.class.getName();
            case "java.math.BigInteger", "java.math.BigDecimal" -> type;
            default -> Object.class.getName();
        };
    }

    private static String box(String type) {
        Class<?> primitive = ConversionManager.getPrimitiveClass(type);
        return primitive != null && primitive.isPrimitive() ? ConversionManager.getObjectClass(primitive).getName() : type;
    }

    /**
     * Returns whether the type says more than <code>Object</code> and exists, unlike a type variable or a missing class.
     */
    private boolean isKnown(String type) {
        if (type == null || type.equals(Object.class.getName())) {
            return false;
        }
        String component = type.replace("[]", "");
        return component.startsWith("[") || ConversionManager.getPrimitiveClass(component) != null || model.isClass(component);
    }

    /**
     * The type of a scalar expression, which keeps unresolved operands separate from incompatible ones.
     */
    private record ScalarType(String type, boolean unresolved, boolean incompatible) {
        String resultType() {
            if (incompatible || Object.class.getName().equals(type)) {
                return Object.class.getName();
            }
            return unresolved ? null : type;
        }
    }

    /**
     * The class an identification variable or a path stands for and, for the values of a map, the class of the keys.
     */
    private record Variable(String type, String keyType) {
    }
}
