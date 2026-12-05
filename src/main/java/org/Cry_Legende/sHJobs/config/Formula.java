package org.Cry_Legende.sHJobs.config;

/**
 * Formule d'XP de config.yml (experience.*xp_formula) : nombres, %level%, + - * /, parenthèses et signe. Exemple :
 * {@code "1000 + (%level% - 1) * 500"}. Lue une fois au chargement pour chaque niveau de la table d'XP.
 */
public final class Formula {

    private final String text;
    private int pos;
    private double level;

    private Formula(String text) {
        this.text = text;
    }

    /**
     * Valeur de la formule pour un niveau.
     *
     * @throws IllegalArgumentException si la formule est mal écrite
     */
    public static double evaluate(String formula, int level) {
        if (formula == null || formula.isBlank()) {
            throw new IllegalArgumentException("empty formula");
        }
        Formula parser = new Formula(formula.replace("%level%", " L "));
        parser.level = level;
        double value = parser.expression();
        parser.skipSpaces();
        if (parser.pos != parser.text.length()) {
            throw new IllegalArgumentException("unexpected '" + parser.text.charAt(parser.pos) + "' at " + parser.pos);
        }
        return value;
    }

    private double expression() {
        double value = term();
        while (true) {
            skipSpaces();
            if (eat('+')) {
                value += term();
            } else if (eat('-')) {
                value -= term();
            } else {
                return value;
            }
        }
    }

    private double term() {
        double value = factor();
        while (true) {
            skipSpaces();
            if (eat('*')) {
                value *= factor();
            } else if (eat('/')) {
                double divisor = factor();
                if (divisor == 0) {
                    throw new IllegalArgumentException("division by zero");
                }
                value /= divisor;
            } else {
                return value;
            }
        }
    }

    private double factor() {
        skipSpaces();
        if (eat('+')) {
            return factor();
        }
        if (eat('-')) {
            return -factor();
        }
        if (eat('(')) {
            double value = expression();
            skipSpaces();
            if (!eat(')')) {
                throw new IllegalArgumentException("missing ')'");
            }
            return value;
        }
        if (eat('L')) {
            return level;
        }
        int start = pos;
        while (pos < text.length() && (Character.isDigit(text.charAt(pos)) || text.charAt(pos) == '.')) {
            pos++;
        }
        if (start == pos) {
            throw new IllegalArgumentException(pos < text.length() ? "unexpected '" + text.charAt(pos) + "'" : "unexpected end");
        }
        return Double.parseDouble(text.substring(start, pos));
    }

    private void skipSpaces() {
        while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
            pos++;
        }
    }

    private boolean eat(char c) {
        if (pos < text.length() && text.charAt(pos) == c) {
            pos++;
            return true;
        }
        return false;
    }
}
