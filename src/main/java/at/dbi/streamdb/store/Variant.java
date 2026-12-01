package at.dbi.streamdb.store;

/**
 * Testvariante: mit/ohne zusätzliche Indizes, mit/ohne JSON-Schema-Validator.
 * Schreibweise: "plain", "index", "schema" oder "index+schema".
 */
public record Variant(boolean indexes, boolean schema) {

    public static final Variant PLAIN = new Variant(false, false);

    public static Variant parse(String s) {
        if (s == null || s.isBlank() || s.equalsIgnoreCase("plain")) {
            return PLAIN;
        }
        boolean idx = false;
        boolean sch = false;
        for (String part : s.toLowerCase().split("[+,]")) {
            switch (part.trim()) {
                case "index", "indexes" -> idx = true;
                case "schema" -> sch = true;
                case "plain", "" -> { }
                default -> throw new IllegalArgumentException("Unbekannte Variante: " + part
                        + " (erlaubt: plain, index, schema, index+schema)");
            }
        }
        return new Variant(idx, sch);
    }

    public String name() {
        if (!indexes && !schema) {
            return "plain";
        }
        return indexes && schema ? "index+schema" : indexes ? "index" : "schema";
    }

    @Override
    public String toString() {
        return name();
    }
}
