package algoduel.tournament;

import algoduel.bots.Level;
import algoduel.history.GameRecord;
import algoduel.log.GameLogger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * Round-robin tournament that plays games in parallel on a thread pool.
 * Every ordered pair of different levels plays "gamesPerPair" games, so each pair meets with both colours.
 *
 * Thread safety: every game creates its own bots and its own board, and the results are collected
 * from the futures in the calling thread. Only the listeners run in worker threads.
 */
public final class TournamentRunner {

    private final GameArena<?, ?> arena;
    private final int threads;
    private final int gamesPerPair;
    private final long baseSeed;
    private final double timeFactor;
    private final List<Consumer<GameRecord>> listeners = new CopyOnWriteArrayList<>();

    /**
     * @param timeFactor thinking time of the bots, 1.0 = normal; the arena uses a small value to finish quickly
     */
    public TournamentRunner(GameArena<?, ?> arena, int threads, int gamesPerPair, long baseSeed, double timeFactor) {
        if (threads < 1 || gamesPerPair < 1 || timeFactor < 0) {
            throw new IllegalArgumentException("threads and gamesPerPair must be at least 1, timeFactor not negative");
        }
        this.arena = arena;
        this.threads = threads;
        this.gamesPerPair = gamesPerPair;
        this.baseSeed = baseSeed;
        this.timeFactor = timeFactor;
    }

    /**
     * Adds a listener that is called after every finished game (progress bar, history file, database).
     * It runs in a worker thread, so it must be thread-safe.
     */
    public void addListener(Consumer<GameRecord> listener) {
        listeners.add(listener);
    }

    /** How many games a tournament with this many players will play. */
    public int totalGames(int playerCount) {
        return playerCount * (playerCount - 1) * gamesPerPair;
    }

    /** Plays the whole tournament and returns the games in a fixed order (independent of thread timing). */
    public List<GameRecord> run(List<Level> levels) throws InterruptedException, ExecutionException {
        List<GameRecord> records = new ArrayList<>();
        // ExecutorService is AutoCloseable (Java 19+): close() waits until all tasks are done
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<GameRecord>> futures = new ArrayList<>();
            long gameNumber = 0;
            for (Level white : levels) {
                for (Level black : levels) {
                    if (white == black) {
                        continue;
                    }
                    for (int i = 0; i < gamesPerPair; i++) {
                        long seed = baseSeed + 2 * gameNumber++;
                        futures.add(pool.submit(() -> playOne(white, black, seed)));
                    }
                }
            }
            for (Future<GameRecord> future : futures) {
                records.add(future.get());
            }
        }
        return records;
    }

    /** One game inside a worker thread. */
    private GameRecord playOne(Level white, Level black, long seed) {
        GameRecord record = arena.play(white, black, seed, timeFactor);
        GameLogger.getInstance().log(arena.name() + " " + white + " vs " + black + " -> " + record.result()
                + " (" + record.moves().size() + " moves)");
        for (Consumer<GameRecord> listener : listeners) {
            try {
                listener.accept(record);
            } catch (RuntimeException e) { // a broken listener must not stop the tournament
                GameLogger.getInstance().log("Listener failed: " + e);
            }
        }
        return record;
    }
}
