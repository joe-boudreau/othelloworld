package com.othelloworld.engine.algorithms

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus
import com.othelloworld.engine.GameStatus.*
import com.othelloworld.engine.evaluation.BoardEvaluator
import com.othelloworld.engine.exceptions.InvalidGameStatusException
import com.othelloworld.engine.getNextPossibleMoves
import com.othelloworld.engine.updateBoardState
import kotlin.time.Duration

class NegamaxSearch(private val searchDepth: Int, private val boardEvaluator: BoardEvaluator): MoveSelectionAlgorithm {

    companion object {
        const val NAME = "negamax"
    }
    override val name = NAME

    private var nodesSearched = 0

    override fun selectMove(board: BoardState, gameStatus: GameStatus, timeBudget: Duration?): BoardState {
        require(timeBudget == null) { "negamax does not support a time budget" }
        nodesSearched = 0 // reset
        val (bestMove, _) = getBestMove(board, gameStatus)

        if (bestMove == -1) {
            throw InvalidGameStatusException(board, gameStatus)
        }

        return updateBoardState(board, gameStatus.blackToMove(), bestMove)
    }

    override fun evaluatePosition(board: BoardState, gameStatus: GameStatus): Double {
        if (gameStatus.isTerminal()) {
            return boardEvaluator.evaluateBoard(board, gameIsOver = true)
        }

        val (_, score) = getBestMove(
            board = board,
            gameStatus = gameStatus,
            depth = searchDepth,
        )
        return if (gameStatus.blackToMove()) score else -score
    }

    /**
     * function negamax(node, depth, color) is
     *     if depth = 0 or node is a terminal node then
     *         return color × the heuristic value of node
     *     value := −∞
     *     for each child of node do
     *         value := max(value, −negamax(child, depth − 1, −color))
     *     return value
     */
    private fun getBestMove(
        board: BoardState,
        gameStatus: GameStatus,
        depth: Int = searchDepth,
    ): Pair<Int, Double> {
        nodesSearched++
        val blackToMove = gameStatus.blackToMove()
        val color = if (blackToMove) 1 else -1

        if (depth == 0 || board.remainingMoves == 0) { // game over, not valid moves
            return -1 to color * boardEvaluator.evaluateBoard(board)
        }

        val moves = getNextPossibleMoves(board, blackToMove)
        if (moves.isEmpty()) {
            if (gameStatus.previousPlayerPassed()) {
                // if the previous player passed, and the current player has no moves either, then the game is over
                return -1 to color * boardEvaluator.evaluateBoard(board, gameIsOver = true)
            }

            val newGameStatus = if (blackToMove) WHITE_TO_MOVE_BLACK_PASSING else BLACK_TO_MOVE_WHITE_PASSING
            val (_, score) = getBestMove(board, newGameStatus, depth)
            return -1 to -1 * score
        }

        var bestMoveAndScore = -1 to Double.NEGATIVE_INFINITY
        for (move in moves) {
            val updatedBoardState = updateBoardState(board, gameStatus.blackToMove(), move)
            val nextStatus = if (blackToMove) WHITE_TO_MOVE else BLACK_TO_MOVE
            val (_, score) = getBestMove(updatedBoardState, nextStatus, depth - 1)

            val currentMoverScore = -1 * score // the current player's motive is to minimize the max score the other player can achieve
            if (currentMoverScore > bestMoveAndScore.second) {
                bestMoveAndScore = move to currentMoverScore
            }
        }
        return bestMoveAndScore
    }
}
