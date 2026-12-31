package dev.valgorithm.domain;

public enum MatchResult {
    WIN("Win"),
    LOSS("Loss"),
    DRAW("Draw"),
    ROLLBACK("Rollback");

    private final String label;

    MatchResult(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static MatchResult fromLabel(String raw) {
        if (raw == null) {
            return ROLLBACK;
        }
        return switch (raw.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "win", "w" -> WIN;
            case "loss", "l" -> LOSS;
            case "draw", "d" -> DRAW;
            default -> ROLLBACK;
        };
    }
}
