package algoduel.bots;

/**
 * Strategy pattern: every bot of every game is a GameBot.
 * The tournament and the game windows only know this interface, so a new bot or a new game
 * can be added without changing them.
 *
 * @param <G> the game (rules model) the bot plays, for example ChessGame
 * @param <M> the move type of that game
 */
public interface GameBot<G, M> {

    /**
     * Chooses a move for the side to move, or null if there is no legal move.
     * The bot gets a copy of the game and must return a legal move, otherwise it loses the game.
     */
    M chooseMove(G game);
}
