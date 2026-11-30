package com.othelloworld.engine.algorithms

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus
import com.othelloworld.engine.evaluation.pieceDiffScore
import com.othelloworld.engine.exceptions.InvalidGameStatusException
import com.othelloworld.engine.getNextPossibleMoves
import com.othelloworld.engine.updateBoardState
import kotlin.time.Duration

/**
 * Always selects the move that flips the most number of pieces for the player to move.
 */
class Greedy: MoveSelectionAlgorithm {

    companion object {
        const val NAME = "greedy"
    }
    override val name = NAME

    override fun selectMove(board: BoardState, gameStatus: GameStatus, timeBudget: Duration?): BoardState {
        val moves = getNextPossibleMoves(board, gameStatus.blackToMove())
        if (moves.isEmpty()) {
            throw InvalidGameStatusException(board, gameStatus)
        }
        val updatedBoardStates = moves.map { updateBoardState(board, gameStatus.blackToMove(), it) }
        return updatedBoardStates.maxByOrNull { if (gameStatus.blackToMove()) it.blackPieceCount else it.whitePieceCount }!!
    }

    override fun evaluatePosition(board: BoardState, gameStatus: GameStatus): Double {
        // not used anywhere but would be how a greedy algorithm would evaluate a position
        return if (gameStatus.blackToMove()) board.pieceDiffScore() else -board.pieceDiffScore()
    }
}
