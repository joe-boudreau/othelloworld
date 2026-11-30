package com.othelloworld.engine.algorithms

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus
import com.othelloworld.engine.GameStatus.*
import com.othelloworld.engine.evaluation.BoardEvaluator
import com.othelloworld.engine.exceptions.InvalidGameStatusException
import com.othelloworld.engine.getNextPossibleMoves
import com.othelloworld.engine.updateBoardState
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.TimeSource

data class MoveSearchResult(val move: Int, val completedDepth: Int)

class NegamaxWithAlphaBetaSearch(
    private val searchDepth: Int? = null,
    private val boardEvaluator: BoardEvaluator,
    private val temperature: Double = 0.0,
    randomSeed: Long = 123456789L,
): MoveSelectionAlgorithm {

    companion object {
        const val NAME = "negamax-alpha-beta"
    }
    override val name = NAME

    init {
        require(searchDepth == null || searchDepth >= 0) { "searchDepth must be non-negative" }
        require(temperature >= 0.0 && temperature.isFinite()) {
            "temperature must be finite and non-negative"
        }
    }

    private val rng = Random(randomSeed)

    override fun selectMove(board: BoardState, gameStatus: GameStatus, timeBudget: Duration?): BoardState {
        val result = if (timeBudget == null) {
            checkNotNull(searchDepth) { "selectMove requires a search depth or time budget" }
            searchMove(board, gameStatus, checkDeadline = null)
        } else {
            searchMove(board, gameStatus, timeBudget)
        }
        return updateBoardState(board, gameStatus.blackToMove(), result.move)
    }

    /**
     * Returns a deterministic score for this position from Black's perspective.
     * Positive values favour Black and negative values favour White.
     */
    override fun evaluatePosition(board: BoardState, gameStatus: GameStatus): Double {
        if (gameStatus.isTerminal()) {
            return boardEvaluator.evaluateBoard(board, gameIsOver = true)
        }

        val currentPlayerScore = negamaxScore(
            board = board,
            gameStatus = gameStatus,
            depth = checkNotNull(searchDepth) { "evaluatePosition requires a searchDepth" },
        )
        return if (gameStatus.blackToMove()) currentPlayerScore else -currentPlayerScore
    }

    /**
     * Searches within a cooperative time budget, capped by searchDepth if supplied.
     * A depth of zero means the result is a legal fallback.
     */
    fun searchMove(board: BoardState, gameStatus: GameStatus, timeBudget: Duration): MoveSearchResult =
        searchMove(board, gameStatus, timeBudget, TimeSource.Monotonic)

    internal fun searchMove(
        board: BoardState,
        gameStatus: GameStatus,
        timeBudget: Duration,
        timeSource: TimeSource,
    ): MoveSearchResult {
        require(timeBudget.isFinite() && timeBudget >= Duration.ZERO) {
            "timeBudget must be finite and non-negative"
        }
        val startedAt = timeSource.markNow()
        return searchMove(board, gameStatus) {
            if (startedAt.elapsedNow() >= timeBudget) throw SearchDeadlineReached()
        }
    }

    private fun searchMove(
        board: BoardState,
        gameStatus: GameStatus,
        checkDeadline: (() -> Unit)?,
    ): MoveSearchResult {
        val moves = if (gameStatus.isTerminal()) emptyList() else
            getNextPossibleMoves(board, gameStatus.blackToMove()).sortedByDescending(this::moveSorter)
        if (moves.isEmpty() || searchDepth == 0) {
            throw InvalidGameStatusException(board, gameStatus)
        }

        val maxDepth = minOf(searchDepth ?: board.remainingMoves, board.remainingMoves)
        var bestMove = moves.first()
        var completedDepth = 0
        var completedScores: List<Pair<Int, Double>>? = null
        try {
            for (depth in 1..maxDepth) {
                // Try the previous iteration's best move first to improve pruning.
                val orderedMoves = if (bestMove != moves.first()) {
                    listOf(bestMove) + moves.filter { it != bestMove }
                } else {
                    moves
                }
                val exactScores = temperature > 0.0 && (checkDeadline != null || depth == maxDepth)
                val iteration = scoreRoot(board, gameStatus, orderedMoves, depth, exactScores, checkDeadline)
                checkDeadline?.invoke()
                bestMove = iteration.bestMove
                completedScores = iteration.scores
                completedDepth = depth
            }
        } catch (_: SearchDeadlineReached) {
            // Only publish results from an iteration that completed within the budget.
        }

        val selectedMove = completedScores?.let(::sampleRootMove) ?: bestMove
        return MoveSearchResult(selectedMove, completedDepth)
    }

    private class SearchDeadlineReached : RuntimeException(null, null, false, false)

    private data class RootSearchResult(
        val bestMove: Int,
        val scores: List<Pair<Int, Double>>?,
    )

    /**
     * Selects the best root move without interpreting fail-soft bounds as exact
     * scores. A bound equal to the incumbent cannot replace it; a genuinely
     * better move must produce a strictly greater score.
     */
    private fun scoreRoot(
        board: BoardState,
        gameStatus: GameStatus,
        moves: List<Int>,
        depth: Int,
        exactScores: Boolean,
        checkDeadline: (() -> Unit)?,
    ): RootSearchResult {
        val blackToMove = gameStatus.blackToMove()
        val nextStatus = if (blackToMove) WHITE_TO_MOVE else BLACK_TO_MOVE
        var bestMove = moves.first()
        var bestScore = Double.NEGATIVE_INFINITY
        val scores = if (exactScores) mutableListOf<Pair<Int, Double>>() else null

        for (move in moves) {
            checkDeadline?.invoke()
            val updatedBoardState = updateBoardState(board, blackToMove, move)
            val opponentScore = negamaxScore(
                board = updatedBoardState,
                gameStatus = nextStatus,
                alpha = Double.NEGATIVE_INFINITY,
                beta = if (exactScores) Double.POSITIVE_INFINITY else -bestScore,
                depth = depth - 1,
                checkDeadline = checkDeadline,
            )
            val currentMoverScore = -opponentScore
            scores?.add(move to currentMoverScore)
            if (currentMoverScore > bestScore) {
                bestMove = move
                bestScore = currentMoverScore
            }
        }

        return RootSearchResult(bestMove, scores)
    }

    /**
     * Scores every root move, then samples one with softmax. Deeper search nodes
     * remain deterministic.
     *
     * Root scores are standardized within the current position before applying
     * temperature. This makes temperature dimensionless, so multiplying or
     * shifting an evaluator's scores does not change the move probabilities.
     */
    private fun sampleRootMove(moveScores: List<Pair<Int, Double>>): Int {
        if (moveScores.size == 1) {
            return moveScores.single().first
        }

        require(moveScores.all { (_, score) -> score.isFinite() }) {
            "board evaluator must return finite scores when temperature is enabled"
        }

        val scores = moveScores.map { it.second }

        // Scaling first avoids overflow while calculating variance for evaluators
        // whose scores have a large (but still finite) magnitude.
        val largestMagnitude = scores.maxOf(::abs)
        val scaledScores = if (largestMagnitude == 0.0) {
            scores
        } else {
            scores.map { it / largestMagnitude }
        }
        val mean = scaledScores.average()
        val standardDeviation = sqrt(
            scaledScores.sumOf { score ->
                val deviation = score - mean
                deviation * deviation
            } / scaledScores.size
        )

        val logits = if (standardDeviation == 0.0) {
            List(moveScores.size) { 0.0 }
        } else {
            val denominator = standardDeviation * temperature
            if (denominator == 0.0) {
                // A positive temperature can still underflow to zero. At that
                // point its intended behavior is indistinguishable from T = 0.
                val bestScore = scaledScores.max()
                scaledScores.map { if (it == bestScore) 0.0 else Double.NEGATIVE_INFINITY }
            } else {
                val bestScore = scaledScores.max()
                scaledScores.map { (it - bestScore) / denominator }
            }
        }

        // Subtracting the largest logit above keeps every exponential in [0, 1],
        // which makes the softmax numerically stable even for small temperatures.
        val weights = logits.map(::exp)
        val sample = rng.nextDouble() * weights.sum()
        var cumulativeWeight = 0.0
        for (index in moveScores.indices) {
            cumulativeWeight += weights[index]
            if (sample < cumulativeWeight) {
                return moveScores[index].first
            }
        }

        // Protect against the final cumulative sum rounding down by a few ulps.
        return moveScores.last().first
    }

    /**
     * function negamax(node, depth, α, β, color) is
     *     if depth = 0 or node is a terminal node then
     *         return color × the heuristic value of node
     *
     *     childNodes := generateMoves(node)
     *     childNodes := orderMoves(childNodes)
     *     value := −∞
     *     foreach child in childNodes do
     *         value := max(value, −negamax(child, depth − 1, −β, −α, −color))
     *         α := max(α, value)
     *         if α ≥ β then
     *             break (* cut-off *)
     *     return value
     */
    private fun negamaxScore(
        board: BoardState,
        gameStatus: GameStatus,
        alpha: Double = Double.NEGATIVE_INFINITY,
        beta: Double = Double.POSITIVE_INFINITY,
        depth: Int,
        checkDeadline: (() -> Unit)? = null,
    ): Double {
        checkDeadline?.invoke()
        val blackToMove = gameStatus.blackToMove()
        val color = if (blackToMove) 1 else -1

        if (depth == 0 || board.remainingMoves == 0) {
            return color * boardEvaluator.evaluateBoard(board)
        }

        val moves = getNextPossibleMoves(board, blackToMove)
        val orderedMoves = moves.sortedByDescending(this::moveSorter)
        if (orderedMoves.isEmpty()) {
            if (gameStatus.previousPlayerPassed()) {
                // if the previous player passed, and the current player has no moves either, then the game is over
                return color * boardEvaluator.evaluateBoard(board, gameIsOver = true)
            }

            val newGameStatus = if (blackToMove) WHITE_TO_MOVE_BLACK_PASSING else BLACK_TO_MOVE_WHITE_PASSING
            val score = negamaxScore(board, newGameStatus, -beta, -alpha, depth, checkDeadline)
            return -1 * score
        }

        var bestScore = Double.NEGATIVE_INFINITY
        var newAlpha = alpha
        for (move in orderedMoves) {
            val updatedBoardState = updateBoardState(board, gameStatus.blackToMove(), move)
            val nextStatus = if (blackToMove) WHITE_TO_MOVE else BLACK_TO_MOVE
            val score = negamaxScore(updatedBoardState, nextStatus, -beta, -newAlpha, depth - 1, checkDeadline)
            val currentMoverScore = -1 * score // the current player's motive is to minimize the max score the other player can achieve
            if (currentMoverScore > bestScore) {
                bestScore = currentMoverScore
            }

            newAlpha = maxOf(newAlpha, currentMoverScore)
            if (newAlpha >= beta) {
                break
            }

        }
        return bestScore
    }


    /**
     * basic sorting by distance from board center
     * notation
     * 63 62 61 60 59 58 57 56
     * 55 54 53 52 51 50 49 48
     * 47 46 45 44 43 42 41 40
     * 39 38 37 36 35 34 33 32
     * 31 30 29 28 27 26 25 24
     * 23 22 21 20 19 18 17 16
     * 15 14 13 12 11 10  9  8
     *  7  6  5  4  3  2  1  0
     *
     * empty
     * 4  3  3  3  3  3  3  4
     * 3  2  2  2  2  2  2  3
     * 3  2  1  1  1  1  2  3
     * 3  2  1  0  0  1  2  3
     * 3  2  1  0  0  1  2  3
     * 3  2  1  1  1  1  2  3
     * 3  2  2  2  2  2  2  3
     * 4  3  3  3  3  3  3  4
     */
    private fun moveSorter(move: Int) = squareSortingScore[move]

    private val squareSortingScore = intArrayOf(
        4, 3, 3, 3, 3, 3, 3, 4,
        3, 2, 2, 2, 2, 2, 2, 3,
        3, 2, 1, 1, 1, 1, 2, 3,
        3, 2, 1, 0, 0, 1, 2, 3,
        3, 2, 1, 0, 0, 1, 2, 3,
        3, 2, 1, 1, 1, 1, 2, 3,
        3, 2, 2, 2, 2, 2, 2, 3,
        4, 3, 3, 3, 3, 3, 3, 4,
    )
}
