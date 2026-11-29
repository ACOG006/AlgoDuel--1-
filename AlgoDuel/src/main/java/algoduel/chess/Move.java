package algoduel.chess;

/**
 * One chess move. Squares are numbered 0-63: a1 = 0, b1 = 1, ... h1 = 7, a2 = 8, ... h8 = 63.
 * promotion is 0 for a normal move, or the piece type (2-5) a pawn turns into.
 * Castling is written as a king move of two squares, en passant as a normal pawn capture.
 */
public record Move(int from, int to, int promotion) {

    private static final String PROMOTION_LETTERS = " pnbrqk";

    public Move(int from, int to) {
        this(from, to, 0);
    }

    /** Square number to text, for example 12 -> "e2". */
    public static String squareName(int square) {
        return "" + (char) ('a' + square % 8) + (square / 8 + 1);
    }

    /** Text to square number, for example "e2" -> 12. */
    public static int square(String name) {
        if (name.length() != 2 || name.charAt(0) < 'a' || name.charAt(0) > 'h'
                || name.charAt(1) < '1' || name.charAt(1) > '8') {
            throw new IllegalArgumentException("Bad square: " + name);
        }
        return (name.charAt(1) - '1') * 8 + (name.charAt(0) - 'a');
    }

    /** Reads text like "e2e4" or "e7e8q". */
    public static Move parse(String text) {
        if (text.length() != 4 && text.length() != 5) {
            throw new IllegalArgumentException("Bad move: " + text);
        }
        int promotion = text.length() == 5 ? PROMOTION_LETTERS.indexOf(text.charAt(4)) : 0;
        if (promotion < 0) {
            throw new IllegalArgumentException("Bad promotion piece in: " + text);
        }
        return new Move(square(text.substring(0, 2)), square(text.substring(2, 4)), promotion);
    }

    @Override
    public String toString() {
        String suffix = promotion == 0 ? "" : String.valueOf(PROMOTION_LETTERS.charAt(promotion));
        return squareName(from) + squareName(to) + suffix;
    }
}
