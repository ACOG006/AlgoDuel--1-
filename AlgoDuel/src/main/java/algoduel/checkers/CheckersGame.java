package algoduel.checkers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Rules engine for Russian checkers (shashki).
 *
 * Board: 8x8, only the dark squares are used (a1 is dark). White starts on ranks 1-3 and moves first.
 *  - A man moves one square diagonally forward. A king moves any distance along a diagonal ("flying king").
 *  - Capturing is COMPULSORY. Men also capture backwards. A king captures a piece at any distance
 *    and may land on any free square behind it.
 *  - A capture continues with the same piece as long as it can capture again (multi-jump).
 *    If a king has a choice of landing squares, it must pick one that allows another capture.
 *  - A man that reaches the last rank during a capture becomes a king at once and goes on capturing as a king.
 *  - Taken pieces stay on the board until the move is finished, so no piece can be jumped twice (Turkish strike).
 *  - The player who cannot move (no pieces or all blocked) loses.
 *  - Draw: 15 moves of each side with only king moves and no capture, or the same position three times.
 *
 * Pieces: +1 white man, +2 white king, -1 black man, -2 black king, 0 empty.
 */
public final class CheckersGame {

    public static final int MAN = 1;
    public static final int KING = 2;

    /** NO_MOVES means: the side to move cannot move and therefore LOSES. */
    public enum Status { ONGOING, NO_MOVES, DRAW_KINGS, DRAW_REPETITION }

    private static final int[] FILE_STEP = {1, 1, -1, -1};
    private static final int[] RANK_STEP = {1, -1, 1, -1};
    private static final int KING_MOVES_FOR_DRAW = 30; // 15 moves of each side = 30 half-moves

    private final int[] board = new int[64];
    private boolean whiteToMove = true;
    private int kingMovesWithoutProgress;
    private Map<String, Integer> seen; // positions seen so far; null in copies made for bot searches

    private CheckersGame() {
    }

    /** The starting position. */
    public static CheckersGame start() {
        CheckersGame game = new CheckersGame();
        for (int square = 0; square < 64; square++) {
            if (isDark(square) && square / 8 <= 2) {
                game.board[square] = MAN;
            } else if (isDark(square) && square / 8 >= 5) {
                game.board[square] = -MAN;
            }
        }
        game.seen = new HashMap<>();
        game.seen.put(game.key(), 1);
        return game;
    }

    /**
     * Builds a position for tests. Eight rows from rank 8 (top) to rank 1:
     * '.' empty, 'w' white man, 'W' white king, 'b' black man, 'B' black king.
     */
    public static CheckersGame fromRows(boolean whiteToMove, String... rows) {
        if (rows.length != 8) {
            throw new IllegalArgumentException("A position needs 8 rows");
        }
        CheckersGame game = new CheckersGame();
        for (int row = 0; row < 8; row++) {
            if (rows[row].length() != 8) {
                throw new IllegalArgumentException("Row " + (8 - row) + " must have 8 characters");
            }
            for (int file = 0; file < 8; file++) {
                int square = (7 - row) * 8 + file;
                int piece = switch (rows[row].charAt(file)) {
                    case '.' -> 0;
                    case 'w' -> MAN;
                    case 'W' -> KING;
                    case 'b' -> -MAN;
                    case 'B' -> -KING;
                    default -> throw new IllegalArgumentException("Bad character '" + rows[row].charAt(file) + "'");
                };
                if (piece != 0 && !isDark(square)) {
                    throw new IllegalArgumentException("Pieces stand only on dark squares");
                }
                game.board[square] = piece;
            }
        }
        game.whiteToMove = whiteToMove;
        game.seen = new HashMap<>();
        game.seen.put(game.key(), 1);
        return game;
    }

    /** A copy for a bot to think on. It does not remember the repetition history. */
    public CheckersGame copy() {
        CheckersGame copy = new CheckersGame();
        System.arraycopy(board, 0, copy.board, 0, 64);
        copy.whiteToMove = whiteToMove;
        copy.kingMovesWithoutProgress = kingMovesWithoutProgress;
        return copy;
    }

    // ------------------------------------------------------------------
    // Reading the position
    // ------------------------------------------------------------------

    public int pieceAt(int square) {
        return board[square];
    }

    public boolean isWhiteToMove() {
        return whiteToMove;
    }

    /** Number of men or kings of one side. */
    public int count(boolean white, boolean kings) {
        int total = 0;
        for (int piece : board) {
            if (piece != 0 && (piece > 0) == white && (Math.abs(piece) == KING) == kings) {
                total++;
            }
        }
        return total;
    }

    public Status status() {
        if (legalMoves().isEmpty()) {
            return Status.NO_MOVES;
        }
        if (kingMovesWithoutProgress >= KING_MOVES_FOR_DRAW) {
            return Status.DRAW_KINGS;
        }
        if (seen != null && seen.getOrDefault(key(), 0) >= 3) {
            return Status.DRAW_REPETITION;
        }
        return Status.ONGOING;
    }

    private static boolean isDark(int square) {
        return (square % 8 + square / 8) % 2 == 0;
    }

    private static boolean onBoard(int file, int rank) {
        return file >= 0 && file < 8 && rank >= 0 && rank < 8;
    }

    private String key() {
        StringBuilder text = new StringBuilder(70);
        for (int piece : board) {
            text.append((char) ('c' + piece));
        }
        return text.append(whiteToMove ? 'w' : 'b').toString();
    }

    // ------------------------------------------------------------------
    // Legal moves
    // ------------------------------------------------------------------

    /** All legal moves. If any capture exists, only captures are returned (capturing is compulsory). */
    public List<CheckersMove> legalMoves() {
        int side = whiteToMove ? 1 : -1;
        List<CheckersMove> captures = new ArrayList<>();
        for (int square = 0; square < 64; square++) {
            if (board[square] * side > 0) {
                int piece = board[square];
                board[square] = 0; // the moving piece leaves its square, so a king can pass over it
                List<Integer> path = new ArrayList<>();
                path.add(square);
                extendCapture(square, Math.abs(piece) == KING, side, path, new ArrayList<>(), captures);
                board[square] = piece;
            }
        }
        if (!captures.isEmpty()) {
            return captures;
        }
        List<CheckersMove> quiet = new ArrayList<>();
        for (int square = 0; square < 64; square++) {
            if (board[square] * side > 0) {
                addQuietMoves(square, side, quiet);
            }
        }
        return quiet;
    }

    /** Legal moves of one piece (the compulsory-capture rule is already applied). */
    public List<CheckersMove> legalMovesFrom(int square) {
        List<CheckersMove> moves = new ArrayList<>();
        for (CheckersMove move : legalMoves()) {
            if (move.from() == square) {
                moves.add(move);
            }
        }
        return moves;
    }

    /** Finds the legal move written like "c3-d4" or "c3:e5". Throws IllegalArgumentException if there is none. */
    public CheckersMove move(String text) {
        for (CheckersMove move : legalMoves()) {
            if (move.toString().equals(text)) {
                return move;
            }
        }
        throw new IllegalArgumentException("No legal move " + text);
    }

    private void addQuietMoves(int square, int side, List<CheckersMove> out) {
        boolean king = Math.abs(board[square]) == KING;
        for (int d = 0; d < 4; d++) {
            if (!king && RANK_STEP[d] != side) {
                continue; // a man only goes forward
            }
            int file = square % 8 + FILE_STEP[d];
            int rank = square / 8 + RANK_STEP[d];
            while (onBoard(file, rank) && board[rank * 8 + file] == 0) {
                out.add(new CheckersMove(List.of(square, rank * 8 + file), List.of()));
                if (!king) {
                    break;
                }
                file += FILE_STEP[d];
                rank += RANK_STEP[d];
            }
        }
    }

    /**
     * Finds every way to continue a capture from "square". The finished moves (no further capture
     * possible) are added to "out". Returns true if at least one capture was possible from here.
     */
    private boolean extendCapture(int square, boolean king, int side, List<Integer> path,
                                  List<Integer> taken, List<CheckersMove> out) {
        boolean any = false;
        for (int d = 0; d < 4; d++) {
            int file = square % 8 + FILE_STEP[d];
            int rank = square / 8 + RANK_STEP[d];
            if (king) { // a king slides over free squares to the first piece
                while (onBoard(file, rank) && board[rank * 8 + file] == 0) {
                    file += FILE_STEP[d];
                    rank += RANK_STEP[d];
                }
            }
            if (!onBoard(file, rank)) {
                continue;
            }
            int victim = rank * 8 + file;
            if (board[victim] * side >= 0 || taken.contains(victim)) {
                continue; // empty, own piece, or a piece that was already jumped in this move
            }
            List<Integer> landings = new ArrayList<>();
            int landFile = file + FILE_STEP[d];
            int landRank = rank + RANK_STEP[d];
            while (onBoard(landFile, landRank) && board[landRank * 8 + landFile] == 0) {
                landings.add(landRank * 8 + landFile);
                if (!king) {
                    break; // a man lands directly behind the piece
                }
                landFile += FILE_STEP[d];
                landRank += RANK_STEP[d];
            }
            if (landings.isEmpty()) {
                continue;
            }
            any = true;
            taken.add(victim);
            List<CheckersMove> continuing = new ArrayList<>();
            List<Integer> deadEnds = new ArrayList<>();
            for (int landing : landings) {
                path.add(landing);
                boolean crowned = king || landing / 8 == promotionRank(side);
                List<CheckersMove> further = new ArrayList<>();
                if (extendCapture(landing, crowned, side, path, taken, further)) {
                    continuing.addAll(further);
                } else {
                    deadEnds.add(landing);
                }
                path.remove(path.size() - 1);
            }
            if (!continuing.isEmpty()) {
                out.addAll(continuing); // landing squares that allow another capture are compulsory
            } else {
                for (int landing : deadEnds) {
                    path.add(landing);
                    out.add(new CheckersMove(path, taken));
                    path.remove(path.size() - 1);
                }
            }
            taken.remove(taken.size() - 1);
        }
        return any;
    }

    private static int promotionRank(int side) {
        return side == 1 ? 7 : 0;
    }

    // ------------------------------------------------------------------
    // Playing a move
    // ------------------------------------------------------------------

    /** Plays a legal move. Throws IllegalArgumentException (and changes nothing) if the move is not legal. */
    public void play(CheckersMove move) {
        if (!legalMoves().contains(move)) {
            throw new IllegalArgumentException("Illegal move " + move);
        }
        apply(move);
        if (seen != null) {
            seen.merge(key(), 1, Integer::sum);
        }
    }

    /** Plays a move that is already known to be legal (used inside bot searches). */
    public void playQuick(CheckersMove move) {
        apply(move);
    }

    private void apply(CheckersMove move) {
        int piece = board[move.from()];
        boolean wasMan = Math.abs(piece) == MAN;
        int side = piece > 0 ? 1 : -1;
        board[move.from()] = 0;
        for (int square : move.captured()) {
            board[square] = 0;
        }
        boolean crowned = !wasMan;
        for (int square : move.path()) {
            if (square / 8 == promotionRank(side)) {
                crowned = true; // reaching the last rank, also in the middle of a capture
            }
        }
        board[move.to()] = side * (crowned ? KING : MAN);

        boolean kingQuietMove = !wasMan && !move.isCapture();
        kingMovesWithoutProgress = kingQuietMove ? kingMovesWithoutProgress + 1 : 0;
        whiteToMove = !whiteToMove;
    }
}
