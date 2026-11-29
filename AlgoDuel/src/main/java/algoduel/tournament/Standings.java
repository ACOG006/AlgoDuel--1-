package algoduel.tournament;

import algoduel.history.GameRecord;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Builds the score table from a list of games. A win is 1 point, a draw 0.5. */
public final class Standings {

    /** One line of the table. */
    public record Row(String bot, int wins, int draws, int losses) {

        public int games() {
            return wins + draws + losses;
        }

        public double points() {
            return wins + draws * 0.5;
        }
    }

    private Standings() {
    }

    /** Rows are sorted by points (highest first), then by bot name. */
    public static List<Row> from(List<GameRecord> records) {
        Map<String, int[]> table = new TreeMap<>(); // bot -> [wins, draws, losses]
        for (GameRecord record : records) {
            int[] white = table.computeIfAbsent(record.white(), name -> new int[3]);
            int[] black = table.computeIfAbsent(record.black(), name -> new int[3]);
            switch (record.result()) {
                case WHITE_WINS -> {
                    white[0]++;
                    black[2]++;
                }
                case BLACK_WINS -> {
                    black[0]++;
                    white[2]++;
                }
                case DRAW -> {
                    white[1]++;
                    black[1]++;
                }
                default -> { } // ONGOING is not stored in history
            }
        }
        List<Row> rows = new ArrayList<>();
        for (Map.Entry<String, int[]> entry : table.entrySet()) {
            int[] score = entry.getValue();
            rows.add(new Row(entry.getKey(), score[0], score[1], score[2]));
        }
        rows.sort(Comparator.comparingDouble(Row::points).reversed().thenComparing(Row::bot));
        return rows;
    }
}
