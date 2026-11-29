package algoduel.tournament;

import algoduel.bots.Level;
import algoduel.history.GameRecord;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Tests for the multithreaded tournament (bots think very briefly so the tests are fast). */
class TournamentRunnerTest {

    private static final double FAST = 0.02;
    private static final List<Level> LEVELS = List.of(Level.NEWBIE, Level.PRO);

    @Test
    void totalGamesIsEveryOrderedPairTimesGamesPerPair() {
        TournamentRunner runner = new TournamentRunner(new CheckersArena(), 2, 3, 1, FAST);
        assertEquals(4 * 3 * 3, runner.totalGames(4));
    }

    @Test
    void checkersTournamentPlaysAllGamesAndCallsListeners() throws Exception {
        TournamentRunner runner = new TournamentRunner(new CheckersArena(), 4, 2, 5, FAST);
        List<GameRecord> heard = new CopyOnWriteArrayList<>();
        runner.addListener(heard::add);
        List<GameRecord> records = runner.run(LEVELS);
        assertEquals(runner.totalGames(LEVELS.size()), records.size());
        assertEquals(records.size(), heard.size());
        for (GameRecord record : records) {
            assertEquals("checkers", record.game());
        }
    }

    @Test
    void chessTournamentWorksToo() throws Exception {
        List<GameRecord> records = new TournamentRunner(new ChessArena(), 2, 1, 5, FAST).run(LEVELS);
        assertEquals(2, records.size());
        assertEquals("chess", records.get(0).game());
    }

    @Test
    void gamesAreReturnedInTheSameOrderWhateverTheThreadCount() throws Exception {
        List<GameRecord> one = new TournamentRunner(new CheckersArena(), 1, 1, 9, FAST).run(LEVELS);
        List<GameRecord> many = new TournamentRunner(new CheckersArena(), 4, 1, 9, FAST).run(LEVELS);
        assertEquals(one.size(), many.size());
        for (int i = 0; i < one.size(); i++) {
            assertEquals(one.get(i).white(), many.get(i).white());
            assertEquals(one.get(i).black(), many.get(i).black());
        }
    }

    @Test
    void brokenListenerDoesNotStopTheTournament() throws Exception {
        TournamentRunner runner = new TournamentRunner(new CheckersArena(), 2, 1, 5, FAST);
        runner.addListener(record -> {
            throw new IllegalStateException("broken");
        });
        assertEquals(2, runner.run(LEVELS).size());
    }

    @Test
    void badSettingsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new TournamentRunner(new CheckersArena(), 0, 1, 1, FAST));
        assertThrows(IllegalArgumentException.class, () -> new TournamentRunner(new CheckersArena(), 1, 0, 1, FAST));
        assertThrows(IllegalArgumentException.class, () -> new TournamentRunner(new CheckersArena(), 1, 1, 1, -1));
    }
}
