package algoduel.checkers;

import algoduel.chess.Move;

import java.util.List;

/**
 * One checkers move. "path" is every square the piece stands on: the start, every landing square
 * of a multi-jump, and the end. "captured" are the squares of the taken pieces (empty for a quiet move).
 * Squares are numbered like in chess: rank * 8 + file, a1 = 0.
 */
public record CheckersMove(List<Integer> path, List<Integer> captured) {

    public CheckersMove {
        path = List.copyOf(path);
        captured = List.copyOf(captured);
    }

    public int from() {
        return path.get(0);
    }

    public int to() {
        return path.get(path.size() - 1);
    }

    public boolean isCapture() {
        return !captured.isEmpty();
    }

    /** Written like in a game record: "c3-d4" for a quiet move, "c3:e5:g7" for a capture. */
    @Override
    public String toString() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < path.size(); i++) {
            if (i > 0) {
                text.append(isCapture() ? ':' : '-');
            }
            text.append(Move.squareName(path.get(i)));
        }
        return text.toString();
    }
}
