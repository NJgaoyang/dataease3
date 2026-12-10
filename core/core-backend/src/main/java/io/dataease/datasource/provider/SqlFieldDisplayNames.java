package io.dataease.datasource.provider;

import io.dataease.extensions.datasource.dto.TableField;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.select.*;

import java.sql.SQLException;
import java.util.*;

/**
 * Optional display-only enrichment of SQL dataset result columns.
 * Resolve physical columns from the original SELECT, never from JDBC output labels alone.
 * An unsupported/ambiguous projection leaves the existing JDBC names untouched.
 */
final class SqlFieldDisplayNames {
    private static final int MAX_TABLES = 32;
    private static final int MAX_COLUMNS = 4096;
    private static final int MAX_DEPTH = 16;

    record TableRef(String catalog, String schema, String name) {}
    record Field(String name, String comment) {}
    @FunctionalInterface interface Metadata {
        List<Field> columns(TableRef table) throws SQLException;
    }

    private record Source(List<String> qualifiers, List<Field> fields) {}

    private final Metadata metadata;
    private final long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
    private final Map<TableRef,List<Field>> cache = new HashMap<>();

    private SqlFieldDisplayNames(Metadata metadata) {
        this.metadata = metadata;
    }

    static void apply(String sql, List<TableField> result, Metadata metadata) throws Exception {
        if (sql == null || sql.length() > 100_000 || result == null || result.isEmpty()
                || result.size() > MAX_COLUMNS) return;
        var statement = CCJSqlParserUtil.parse(sql,
                parser -> parser.withTimeOut(500).withAllowComplexParsing(false).withSquareBracketQuotation(true));
        if (!(statement instanceof Select select)) return;
        var projected = new SqlFieldDisplayNames(metadata).resolve(select, Map.of(), 0);
        if (projected == null || projected.size() != result.size()) return;

        // First verify the entire result shape. Do not partially apply a wrong star expansion.
        for (int i = 0; i < result.size(); i++) {
            String name = projected.get(i).name();
            // JDBC preview metadata may expose the physical name separately from
            // the SELECT label. Both are captured before changing display names.
            if (name != null && !same(name, result.get(i).getName())
                    && !same(name, result.get(i).getOriginName())) return;
        }
        for (int i = 0; i < result.size(); i++) {
            String comment = projected.get(i).comment();
            if (comment != null && !comment.isBlank()) result.get(i).setName(comment);
        }
    }

    private List<Field> resolve(Select select, Map<String,List<Field>> inherited, int depth) throws SQLException {
        if (depth > MAX_DEPTH || select == null) return null;
        var ctes = new LinkedHashMap<>(inherited);
        if (select.getWithItemsList() != null) {
            for (var item : select.getWithItemsList()) {
                if (item.isRecursive() || item.getAlias() == null
                        || (item.getWithItemList() != null && !item.getWithItemList().isEmpty())) return null;
                String name = identifier(item.getAlias().getName());
                var fields = resolve(item.getSelect(), ctes, depth + 1);
                if (name == null || fields == null) return null;
                ctes.put(name, fields);
            }
        }
        if (select instanceof ParenthesedSelect nested)
            return resolve(nested.getSelect(), ctes, depth + 1);
        if (!(select instanceof PlainSelect plain) || plain.getSelectItems() == null) return null;

        var sources = new ArrayList<Source>();
        if (plain.getFromItem() != null) {
            var source = source(plain.getFromItem(), ctes, depth);
            if (source == null) return null;
            sources.add(source);
        }
        if (plain.getJoins() != null) {
            if (plain.getJoins().size() >= MAX_TABLES) return null;
            for (var join : plain.getJoins()) {
                // USING/NATURAL can merge or reorder star projections.
                if (join.isNatural() || (join.getUsingColumns() != null && !join.getUsingColumns().isEmpty())) return null;
                var source = source(join.getRightItem(), ctes, depth);
                if (source == null) return null;
                sources.add(source);
            }
        }

        var projected = new ArrayList<Field>();
        for (var item : plain.getSelectItems()) {
            var expression = item.getExpression();
            if (item.getAlias() != null) {
                // Explicit aliases win, even when identical to the original field name.
                projected.add(new Field(identifier(item.getAlias().getName()), null));
            } else if (expression instanceof AllColumns star) {
                if ((star.getExceptColumns() != null && !star.getExceptColumns().isEmpty())
                        || (star.getReplaceExpressions() != null && !star.getReplaceExpressions().isEmpty())) return null;
                var expansion = sources;
                if (star instanceof AllTableColumns qualified) {
                    var match = qualifiedSources(sources, qualified.getTable());
                    if (match.size() != 1) return null;
                    expansion = new ArrayList<>(match);
                }
                if (expansion.isEmpty()) return null;
                for (var source : expansion) projected.addAll(source.fields());
            } else if (expression instanceof Column column) {
                String name = identifier(column.getColumnName());
                var candidates = column.getTable() == null || column.getTable().getName() == null
                        ? sources : qualifiedSources(sources, column.getTable());
                var matches = candidates.stream().flatMap(s -> s.fields().stream())
                        .filter(f -> same(f.name(), name)).toList();
                projected.add(new Field(name, matches.size() == 1 ? matches.getFirst().comment() : null));
            } else {
                // Aggregates, constants, expressions and vendor-specific outputs do not inherit comments.
                projected.add(new Field(null, null));
            }
            if (projected.size() > MAX_COLUMNS) return null;
        }
        return projected;
    }

    private Source source(FromItem item, Map<String,List<Field>> ctes, int depth) throws SQLException {
        if (item == null || item.getPivot() != null || item.getUnPivot() != null) return null;
        var alias = item.getAlias();
        if (alias != null && alias.getAliasColumns() != null && !alias.getAliasColumns().isEmpty()) return null;
        if (item instanceof Table table) {
            var ref = new TableRef(table.getDatabase() == null ? null : identifier(table.getDatabase().getDatabaseName()),
                    identifier(table.getSchemaName()), identifier(table.getName()));
            if (ref.name() == null) return null;
            List<Field> fields = null;
            if (ref.catalog() == null && ref.schema() == null) {
                var matches = ctes.entrySet().stream().filter(e -> same(e.getKey(), ref.name())).toList();
                if (matches.size() > 1) return null;
                if (matches.size() == 1) fields = matches.getFirst().getValue();
            }
            if (fields == null) {
                if (!cache.containsKey(ref)) {
                    if (cache.size() >= MAX_TABLES || System.nanoTime() >= deadline) return null;
                    var loaded = metadata.columns(ref);
                    if (loaded == null || loaded.isEmpty() || loaded.size() > MAX_COLUMNS) return null;
                    cache.put(ref, List.copyOf(loaded));
                }
                fields = cache.get(ref);
            }
            var qualifiers = new ArrayList<String>();
            if (alias != null) qualifiers.add(identifier(alias.getName()));
            else {
                qualifiers.add(ref.name());
                if (ref.schema() != null) qualifiers.add(ref.schema() + "." + ref.name());
                if (ref.catalog() != null && ref.schema() != null)
                    qualifiers.add(ref.catalog() + "." + ref.schema() + "." + ref.name());
            }
            return new Source(qualifiers, fields);
        }
        if (item instanceof ParenthesedSelect nested && alias != null) {
            var fields = resolve(nested, ctes, depth + 1);
            return fields == null ? null : new Source(List.of(identifier(alias.getName())), fields);
        }
        return null;
    }

    private static List<Source> qualifiedSources(List<Source> sources, Table table) {
        if (table == null) return List.of();
        var parts = new ArrayList<String>();
        if (table.getDatabase() != null && table.getDatabase().getDatabaseName() != null)
            parts.add(identifier(table.getDatabase().getDatabaseName()));
        if (table.getSchemaName() != null) parts.add(identifier(table.getSchemaName()));
        parts.add(identifier(table.getName()));
        String qualifier = String.join(".", parts);
        return sources.stream().filter(s -> s.qualifiers().stream().anyMatch(q -> same(q, qualifier))).toList();
    }

    private static boolean same(String left, String right) {
        return left != null && right != null && left.equalsIgnoreCase(right);
    }

    private static String identifier(String raw) {
        if (raw == null || raw.isBlank()) return null;
        if (raw.length() > 1) {
            char first = raw.charAt(0), last = raw.charAt(raw.length() - 1);
            if ((first == last && (first == '"' || first == 96)) || (first == '[' && last == ']')) {
                return raw.substring(1, raw.length() - 1).replace("" + last + last, "" + last);
            }
        }
        return raw;
    }
}
