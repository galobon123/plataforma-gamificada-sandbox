package ar.edu.utn.frc.tup.p4.sql.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the SQL part of an answer key from the mapping the YAML produced. It
 * only checks the shape; whether the scripts are acceptable is
 * {@link SqlKeyValidator}'s job.
 */
@SuppressWarnings("PMD.CommentSize")
public final class SqlKeyParser {

    /**
     * Path of the optional text the editor starts with, relative to the repository root.
     */
    public static final String STARTER_PATH = "starter.sql";

    private SqlKeyParser() {
    }

    /**
     * Parses the SQL part of a key.
     * @param root the top-level mapping of the answer key
     * @param problems where the problems found are added
     * @return the SQL key
     */
    public static SqlAnswerKey parse(Map<?, ?> root, List<String> problems) {
        SqlKind kind = kind(root.get("kind"), problems);
        return new SqlAnswerKey(kind, text(root.get("schema")), datasets(root.get("datasets"), problems),
                text(root.get("reference")), text(root.get("verify_query")), compare(root.get("compare"), problems));
    }

    private static SqlKind kind(Object value, List<String> problems) {
        String name = text(value);
        if (name == null) {
            problems.add("kind is required: QUERY, DML or DDL");
            return null;
        }
        try {
            return SqlKind.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            problems.add("kind has an unknown value: " + name);
            return null;
        }
    }

    private static List<SqlDataset> datasets(Object value, List<String> problems) {
        List<SqlDataset> datasets = new ArrayList<>();
        if (value == null) {
            return datasets;
        }
        if (!(value instanceof List<?> listed)) {
            problems.add("datasets must be a list");
            return datasets;
        }
        for (Object item : listed) {
            if (item instanceof Map<?, ?> map) {
                datasets.add(new SqlDataset(text(map.get("id")), text(map.get("seed"))));
            } else {
                problems.add("every entry of datasets must be a mapping with id and seed");
            }
        }
        return datasets;
    }

    private static SqlCompareSpec compare(Object value, List<String> problems) {
        if (value == null) {
            return SqlCompareSpec.defaults();
        }
        if (!(value instanceof Map<?, ?> map)) {
            problems.add("compare must be a mapping");
            return SqlCompareSpec.defaults();
        }
        SqlCompareSpec.ColumnNames names = null;
        if (map.get("column_names") != null) {
            try {
                names = SqlCompareSpec.ColumnNames.valueOf(text(map.get("column_names")).trim()
                        .toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                problems.add("compare.column_names must be MATCH or IGNORE");
            }
        }
        return new SqlCompareSpec(Boolean.TRUE.equals(map.get("ordered")), names, tolerance(map.get("numeric_tolerance"),
                problems));
    }

    private static BigDecimal tolerance(Object value, List<String> problems) {
        if (value == null) {
            return BigDecimal.ZERO;
        }
        try {
            return new BigDecimal(String.valueOf(value));
        } catch (NumberFormatException notNumber) {
            problems.add("compare.numeric_tolerance must be a number");
            return BigDecimal.ZERO;
        }
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }
}
