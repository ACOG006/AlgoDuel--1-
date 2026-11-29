package algoduel.chess;

import algoduel.bots.GameBot;
import algoduel.bots.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Chess bot with four strength levels. It is a normal alpha-beta search (negamax):
 * try every move, let the opponent answer, and keep the move whose worst case is best.
 *
 *  NEWBIE       looks 1 move ahead, often plays a random move
 *  PRO          looks 1 move ahead and always takes the best material gain
 *  MASTER       looks 3 moves ahead (about 1 second)
 *  GRANDMASTER  deepens the search move by move until its time is over (about 2 seconds)
 *
 * "noise" lets a bot pick randomly between moves that are almost equally good,
 * so two games do not look the same. A bigger noise means a weaker, less exact bot.
 * One bot object is used for one game at a time (it keeps search counters).
 */
public final class ChessBot implements GameBot<ChessGame, Move> {

    private static final int MATE = 100_000;
    private static final int INFINITY = 1_000_000;
    private static final int[] VALUE = {0, 100, 320, 330, 500, 900, 0}; // pawn .. king

    /** Search settings of one level. */
    private record Settings(int maxDepth, long millis, boolean calmSearch, int noise, double blunder) {
    }

    /** Thrown inside the search when the time is over. It carries no stack trace, so it is cheap. */
    private static final class TimeUp extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TimeUp() {
            super(null, null, false, false);
        }
    }

    private final Settings settings;
    private final Random random;
    private long deadline;
    private boolean timed;
    private long nodes;

    public ChessBot(Level level, long seed) {
        this(level, seed, 1.0);
    }

    /** timeFactor shortens the thinking time (the tournament uses a small factor to finish quickly). */
    public ChessBot(Level level, long seed, double timeFactor) {
        Settings base = switch (level) {
            case NEWBIE -> new Settings(1, 0, false, 150, 0.30);
            case PRO -> new Settings(1, 0, true, 15, 0.0);
            case MASTER -> new Settings(3, 1000, true, 6, 0.0);
            case GRANDMASTER -> new Settings(8, 2000, true, 2, 0.0);
        };
        this.settings = new Settings(base.maxDepth(), (long) (base.millis() * timeFactor),
                base.calmSearch(), base.noise(), base.blunder());
        this.random = new Random(seed);
    }

    /** Picks a move for the side to move. Returns null only if there is no legal move. */
    @Override
    public Move chooseMove(ChessGame game) {
        List<Move> moves = game.legalMoves();
        if (moves.isEmpty()) {
            return null;
        }
        if (moves.size() == 1 || random.nextDouble() < settings.blunder()) {
            return moves.get(random.nextInt(moves.size()));
        }

        deadline = System.nanoTime() + settings.millis() * 1_000_000L;
        nodes = 0;
        List<Move> ordered = sortByPromise(game, moves);
        int[] scores = new int[ordered.size()];
        List<Move> finished = ordered; // the move list of the last completed depth
        int[] finishedScores = null;

        try {
            for (int depth = 1; depth <= settings.maxDepth(); depth++) {
                timed = depth > 1; // depth 1 must always finish
                int[] now = new int[ordered.size()];
                int best = -INFINITY;
                for (int i = 0; i < ordered.size(); i++) {
                    ChessGame next = game.copy();
                    next.playQuick(ordered.get(i));
                    // moves worse than (best - noise) can be cut off early: we would never pick them
                    int alpha = Math.max(-INFINITY, best - settings.noise());
                    now[i] = -negamax(next, depth - 1, -INFINITY, -alpha, 1);
                    best = Math.max(best, now[i]);
                }
                finished = new ArrayList<>(ordered);
                finishedScores = now;
                scores = now;
                if (best >= MATE - 100 || System.nanoTime() > deadline && depth > 1) {
                    break; // a forced mate is found, or no time for another depth
                }
                ordered = sortByScore(ordered, now); // best moves first = more cut-offs next depth
            }
        } catch (TimeUp ignored) {
            // the unfinished depth is thrown away; the last finished depth is used
        }
        return pickAmongBest(finished, finishedScores != null ? finishedScores : scores);
    }

    /** Randomly picks one of the moves that are within "noise" of the best score. */
    private Move pickAmongBest(List<Move> moves, int[] scores) {
        int best = -INFINITY;
        for (int score : scores) {
            best = Math.max(best, score);
        }
        List<Move> candidates = new ArrayList<>();
        for (int i = 0; i < moves.size(); i++) {
            // strictly greater: a move that was cut off early only has an upper bound that can
            // sit exactly on the limit, and such a move may in truth be a blunder
            if (scores[i] > best - settings.noise()) {
                candidates.add(moves.get(i));
            }
        }
        return candidates.get(random.nextInt(candidates.size()));
    }

    // ------------------------------------------------------------------
    // Search
    // ------------------------------------------------------------------

    /** Score of the position for the side to move. Higher is better for that side. */
    private int negamax(ChessGame game, int depth, int alpha, int beta, int ply) {
        if (timed && (++nodes & 511) == 0 && System.nanoTime() > deadline) {
            throw new TimeUp();
        }
        if (depth <= 0) {
            return settings.calmSearch() ? calmSearch(game, alpha, beta, 0) : evaluate(game);
        }
        List<Move> moves = game.legalMoves();
        if (moves.isEmpty()) {
            return game.inCheck() ? -MATE + ply : 0; // mate (sooner is better for the winner) or stalemate
        }
        moves = sortByPromise(game, moves);
        int best = -INFINITY;
        for (Move move : moves) {
            ChessGame next = game.copy();
            next.playQuick(move);
            int score = -negamax(next, depth - 1, -beta, -alpha, ply + 1);
            best = Math.max(best, score);
            alpha = Math.max(alpha, best);
            if (alpha >= beta) {
                break; // the opponent would never allow this line
            }
        }
        return best;
    }

    /**
     * At the end of the search we keep playing captures only, so the bot does not stop
     * in the middle of an exchange and think it won a queen for free.
     */
    private int calmSearch(ChessGame game, int alpha, int beta, int depth) {
        int standPat = evaluate(game);
        if (standPat >= beta || depth >= 6) {
            return standPat;
        }
        alpha = Math.max(alpha, standPat);
        for (Move move : sortByPromise(game, game.legalCaptures())) {
            ChessGame next = game.copy();
            next.playQuick(move);
            int score = -calmSearch(next, -beta, -alpha, depth + 1);
            if (score >= beta) {
                return score;
            }
            alpha = Math.max(alpha, score);
        }
        return alpha;
    }

    // ------------------------------------------------------------------
    // Move order
    // ------------------------------------------------------------------

    /** Captures of big pieces by small pieces first, then promotions, then quiet moves. */
    private static List<Move> sortByPromise(ChessGame game, List<Move> moves) {
        int[] keys = new int[moves.size()];
        for (int i = 0; i < keys.length; i++) {
            Move move = moves.get(i);
            int victim = Math.abs(game.pieceAt(move.to()));
            int attacker = Math.abs(game.pieceAt(move.from()));
            int key = 0;
            if (victim != 0) {
                key = 10 * VALUE[victim] - VALUE[attacker] + 1000;
            } else if (game.isCapture(move)) {
                key = 1000 + 10 * VALUE[1]; // en passant
            }
            if (move.promotion() != 0) {
                key += VALUE[move.promotion()];
            }
            keys[i] = key;
        }
        return sortByScore(moves, keys);
    }

    /** Returns the moves sorted by their number, highest first (stable). */
    private static List<Move> sortByScore(List<Move> moves, int[] keys) {
        List<Integer> index = new ArrayList<>();
        for (int i = 0; i < moves.size(); i++) {
            index.add(i);
        }
        index.sort((a, b) -> Integer.compare(keys[b], keys[a]));
        List<Move> sorted = new ArrayList<>(moves.size());
        for (int i : index) {
            sorted.add(moves.get(i));
        }
        return sorted;
    }

    // ------------------------------------------------------------------
    // Evaluation
    // ------------------------------------------------------------------

    /**
     * Static score for the side to move, in hundredths of a pawn: material plus a small
     * bonus for good squares (centre for knights and bishops, advanced pawns, a safe king),
     * plus 30 for owning both bishops.
     */
    public static int evaluate(ChessGame game) {
        int bigMaterial = 0;
        for (int square = 0; square < 64; square++) {
            int type = Math.abs(game.pieceAt(square));
            if (type >= ChessGame.KNIGHT && type <= ChessGame.QUEEN) {
                bigMaterial += VALUE[type];
            }
        }
        boolean endgame = bigMaterial < 2600;

        int score = 0;
        int whiteBishops = 0;
        int blackBishops = 0;
        for (int square = 0; square < 64; square++) {
            int piece = game.pieceAt(square);
            if (piece == 0) {
                continue;
            }
            boolean white = piece > 0;
            int type = Math.abs(piece);
            int relative = white ? square : square ^ 56; // mirror the board for black
            int value = VALUE[type] + squareBonus(type, relative, endgame);
            score += white ? value : -value;
            if (type == ChessGame.BISHOP) {
                if (white) {
                    whiteBishops++;
                } else {
                    blackBishops++;
                }
            }
        }
        if (whiteBishops >= 2) {
            score += 30;
        }
        if (blackBishops >= 2) {
            score -= 30;
        }
        return game.isWhiteToMove() ? score : -score;
    }

    /** Bonus for standing on a good square. "square" is seen from the owner's side (rank 0 = home rank). */
    private static int squareBonus(int type, int square, boolean endgame) {
        int file = square % 8;
        int rank = square / 8;
        int centre = 7 - Math.max(Math.abs(2 * file - 7), Math.abs(2 * rank - 7)); // 0 at the edge .. 6 in the middle
        return switch (type) {
            case ChessGame.PAWN -> (rank - 1) * 8 + ((file == 3 || file == 4) ? 6 : 0);
            case ChessGame.KNIGHT -> centre * 6;
            case ChessGame.BISHOP -> centre * 3;
            case ChessGame.ROOK -> rank == 6 ? 20 : 0;
            case ChessGame.QUEEN -> centre;
            default -> endgame ? centre * 6 : -rank * 12 + Math.abs(2 * file - 7) * 3; // king
        };
    }
}
