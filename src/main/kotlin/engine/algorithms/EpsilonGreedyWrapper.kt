package com.othelloworld.engine.algorithms

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus
import kotlin.time.Duration

class EpsilonGreedyWrapper(
    val internalSelectionAlgorithm: MoveSelectionAlgorithm,
    val epsilon: Double = 0.1
) : MoveSelectionAlgorithm {

    override val name = "epsGreedy(${internalSelectionAlgorithm.name})"

    private val randomSelection = RandomSelection()

    override fun selectMove(
        board: BoardState,
        gameStatus: GameStatus,
        timeBudget: Duration?,
    ): BoardState {
        val rand = kotlin.random.Random.nextDouble()
        return if (rand < epsilon) {
            randomSelection.selectMove(board, gameStatus, timeBudget)
        } else {
            internalSelectionAlgorithm.selectMove(board, gameStatus, timeBudget)
        }
    }

    override fun evaluatePosition(board: BoardState, gameStatus: GameStatus) =
        internalSelectionAlgorithm.evaluatePosition(board, gameStatus)
}
