package algoduel.checkers;

import algoduel.bots.GameBot;
import algoduel.bots.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Checkers bot with four strength levels, the same idea as ChessBot: alpha-beta search,
 * deeper and longer for stronger levels, and "noise" so weaker levels choose between nearly equal moves.
 * Because capturing is compulsory, the search keeps going while the side to move must capture
 * (so it never stops in the middle of an exchange).
 */
public final class CheckersBot implements GameBot<CheckersGame, CheckersMove> {

    private static final int MATE = 100_000;
    private static final int INFINITY = 1_000_000;
    private static final int MAN_VALUE = 100;
    private static final int KING_VALUE = 320;
    private static final int MAX_EXTENSION = 8;

    private record Settings(int maxDepth, long millis, int noise, double blunder) {
    }

    /** Thrown inside the search when the time is over. */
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

    public CheckersBot(Level level, long seed) {
        this(level, seed, 1.0);
    }

    /** timeFactor shortens the thinking time (the tournament uses a small factor to finish quickly). */
    public CheckersBot(Level level, long seed, double timeFactor) {
        Settings base = switch (level) {
            case NEWBIE -> new Settings(1, 0, 150, 0.30);
            case PRO -> new Settings(3, 0, 15, 0.0);
            case MASTER -> new Settings(7, 1000, 6, 0.0);
            case GRANDMASTER -> new Settings(16, 2000, 2, 0.0);
        };
        this.settings = new Settings(base.maxDepth(), (long) (base.millis() * timeFactor), base.noise(), base.blunder());
        this.random = new Random(seed);
    }

    @Override
    public CheckersMove chooseMove(CheckersGame game) {
        List<CheckersMove> moves = game.legalMoves();
        if (moves.isEmpty()) {
            return null;
        }
        if (moves.size() == 1 || random.nextDouble() < settings.blunder()) {
            return moves.get(random.nextInt(moves.size()));
        }

        deadline = System.nanoTime() + settings.millis() * 1_000_000L;
        nodes = 0;
        List<CheckersMove> ordered = sortByPromise(moves);
        List<CheckersMove> finished = ordered;
        int[] finishedScores = null;

        try {
            for (int depth = 1; depth <= settings.maxDepth(); depth++) {
                timed = depth > 1 && settings.millis() > 0;
                int[] now = new int[ordered.size()];
                int best = -INFINITY;
                for (int i = 0; i < ordered.size(); i++) {
                    CheckersGame next = game.copy();
                    next.playQuick(ordered.get(i));
                    int alpha = Math.max(-INFINITY, best - settings.noise());
                    now[i] = -negamax(next, depth - 1, -INFINITY, -alpha, 1, 0);
                    best = Math.max(best, now[i]);
                }
                finished = new ArrayList<>(ordered);
                finishedScores = now;
                if (best >= MATE - 100 || settings.millis() > 0 && System.nanoTime() > deadline) {
                    break;
                }
                ordered = sortByScore(ordered, now);
            }
        } catch (TimeUp ignored) {
            // the unfinished depth is thrown away; the last finished depth is used
        }
        return pickAmongBest(finished, finishedScores);
    }

    /** Randomly picks one of the moves that are within "noise" of the best score (strictly, see ChessBot). */
    private CheckersMove pickAmongBest(List<CheckersMove> moves, int[] scores) {
        int best = -INFINITY;
        for (int score : scores) {
            best = Math.max(best, score);
        }
        List<CheckersMove> candidates = new ArrayList<>();
        for (int i = 0; i < moves.size(); i++) {
            if (scores[i] > best - settings.noise()) {
                candidates.add(moves.get(i));
            }
        }
        return candidates.get(random.nextInt(candidates.size()));
    }

    // ------------------------------------------------------------------
    // Search
    // ------------------------------------------------------------------

    private int negamax(CheckersGame game, int depth, int alpha, int beta, int ply, int extension) {
        if (timed && (++nodes & 511) == 0 && System.nanoTime() > deadline) {
            throw new TimeUp();
        }
        List<CheckersMove> moves = game.legalMoves();
        if (moves.isEmpty()) {
            return -MATE + ply; // the side to move has no move and loses
        }
        if (depth <= 0) {
            // at the end of the search a compulsory capture is played out, quiet positions are counted
            if (!moves.get(0).isCapture() || extension >= MAX_EXTENSION) {
                return evaluate(game);
            }
            extension++;
        }
        moves = sortByPromise(moves);
        int best = -INFINITY;
        for (CheckersMove move : moves) {
            CheckersGame next = game.copy();
            next.playQuick(move);
            int score = -negamax(next, depth - 1, -beta, -alpha, ply + 1, extension);
            best = Math.max(best, score);
            alpha = Math.max(alpha, best);
            if (alpha >= beta) {
                break;
            }
        }
        return best;
    }

    /** Longer captures first, then moves that bring a man closer to the last rank. */
    private static List<CheckersMove> sortByPromise(List<CheckersMove> moves) {
        int[] keys = new int[moves.size()];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = moves.get(i).captured().size() * 100 + moves.get(i).to() / 8;
        }
        return sortByScore(moves, keys);
    }

    private static List<CheckersMove> sortByScore(List<CheckersMove> moves, int[] keys) {
        List<Integer> index = new ArrayList<>();
        for (int i = 0; i < moves.size(); i++) {
            index.add(i);
        }
        index.sort((a, b) -> Integer.compare(keys[b], keys[a]));
        List<CheckersMove> sorted = new ArrayList<>(moves.size());
        for (int i : index) {
            sorted.add(moves.get(i));
        }
        return sorted;
    }

    // ------------------------------------------------------------------
    // Evaluation
    // ------------------------------------------------------------------

    /**
     * Static score for the side to move, in hundredths of a man: a man is 100, a king 320.
     * Men get a bonus for every rank they advanced and for the centre; a man on the home rank
     * keeps the enemy from crowning, so it also gets a small bonus.
     */
    public static int evaluate(CheckersGame game) {
        int score = 0;
        for (int square = 0; square < 64; square++) {
            int piece = game.pieceAt(square);
            if (piece == 0) {
                continue;
            }
            boolean white = piece > 0;
            int file = square % 8;
            int rank = white ? square / 8 : 7 - square / 8; // rank seen from the owner's side
            int centre = 3 - Math.max(Math.abs(2 * file - 7), Math.abs(2 * rank - 7)) / 2; // about 0..3
            int value;
            if (Math.abs(piece) == CheckersGame.KING) {
                value = KING_VALUE + centre * 4;
            } else {
                value = MAN_VALUE + rank * 4 + Math.max(0, centre) * 2 + (rank == 0 ? 8 : 0);
            }
            score += white ? value : -value;
        }
        return game.isWhiteToMove() ? score : -score;
    }
}
