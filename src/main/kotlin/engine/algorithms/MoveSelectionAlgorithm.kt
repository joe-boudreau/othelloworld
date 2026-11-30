package com.othelloworld.engine.algorithms

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.GameStatus
import com.othelloworld.engine.exceptions.InvalidGameStatusException
import kotlin.time.Duration

interface MoveSelectionAlgorithm {

    val name: String

    /**
     * [timeBudget] is a cooperative search limit when supplied.
     * Algorithms with no tree search can select a move directly.
     * @throws InvalidGameStatusException
     * @throws IllegalArgumentException if the algorithm requires a fixed-depth search and a budget is supplied
     */
    fun selectMove(board: BoardState, gameStatus: GameStatus, timeBudget: Duration? = null): BoardState

    fun evaluatePosition(board: BoardState, gameStatus: GameStatus): Double
}
