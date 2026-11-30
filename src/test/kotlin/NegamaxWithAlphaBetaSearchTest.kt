package com.othelloworld

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.Engine
import com.othelloworld.engine.GameStatus.BLACK_TO_MOVE
import com.othelloworld.engine.GameStatus.WHITE_TO_MOVE
import com.othelloworld.engine.STARTING_STATE
import com.othelloworld.engine.algorithms.EpsilonGreedyWrapper
import com.othelloworld.engine.algorithms.NegamaxWithAlphaBetaSearch
import com.othelloworld.engine.evaluation.BoardEvaluator
import com.othelloworld.engine.getNextPossibleMoves
import com.othelloworld.engine.updateBoardState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

class NegamaxWithAlphaBetaSearchTest {

    @Test
    fun `engine forwards the move budget through an algorithm wrapper`() {
        val search = NegamaxWithAlphaBetaSearch(boardEvaluator = evaluator(emptyMap()))
        val engine = Engine(EpsilonGreedyWrapper(search, epsilon = 0.0))
        val expectedMove = search.searchMove(STARTING_STATE, BLACK_TO_MOVE, Duration.ZERO).move

        assertEquals(
            engine.makePlayerMove(STARTING_STATE, BLACK_TO_MOVE, expectedMove),
            engine.makeEngineMove(STARTING_STATE, BLACK_TO_MOVE, Duration.ZERO),
        )
    }

    @Test
    fun `timed search keeps the completed depth when the next iteration expires`() {
        val clock = TestTimeSource()
        val budget = 10.milliseconds
        val moves = getNextPossibleMoves(STARTING_STATE, blackToMove = true)
        val rootScores = scoredStartingMoves()
        var evaluations = 0
        val evaluator = object : BoardEvaluator {
            override fun evaluateBoard(board: BoardState, gameIsOver: Boolean?): Double {
                if (++evaluations > moves.size) clock += budget
                return rootScores[board] ?: 0.0
            }
        }
        val search = NegamaxWithAlphaBetaSearch(boardEvaluator = evaluator)

        val result = search.searchMove(STARTING_STATE, BLACK_TO_MOVE, budget, clock)

        assertEquals(1, result.completedDepth)
        assertEquals(moves.last(), result.move)
        assertTrue(evaluations > moves.size)
    }

    @Test
    fun `timed search returns a legal fallback if no depth completes`() {
        val search = NegamaxWithAlphaBetaSearch(searchDepth = 3, boardEvaluator = evaluator(emptyMap()))

        val result = search.searchMove(STARTING_STATE, BLACK_TO_MOVE, Duration.ZERO)

        assertEquals(0, result.completedDepth)
        assertTrue(result.move in getNextPossibleMoves(STARTING_STATE, blackToMove = true))
    }

    @Test
    fun `timed search stops at the configured depth when time remains`() {
        val board = failSoftTieBoard()
        val search = NegamaxWithAlphaBetaSearch(searchDepth = 4, boardEvaluator = pieceDifferenceEvaluator)

        val result = search.searchMove(board, WHITE_TO_MOVE, 10.milliseconds, TestTimeSource())

        assertEquals(4, result.completedDepth)
        assertTrue(updateBoardState(board, blackToMove = false, result.move) in bestBoards(board))
    }

    @Test
    fun `timed search without a depth cap stops after searching the remaining placements`() {
        val board = BoardState(whitePositions = 2L, blackPositions = 3L.inv())
        val search = NegamaxWithAlphaBetaSearch(boardEvaluator = pieceDifferenceEvaluator)

        val result = search.searchMove(board, BLACK_TO_MOVE, 10.milliseconds, TestTimeSource())

        assertEquals(1, result.completedDepth)
        assertEquals(0, result.move)
    }

    @Test
    fun `zero temperature always chooses the highest scoring move`() {
        val scoredBoards = scoredStartingMoves()
        val search = NegamaxWithAlphaBetaSearch(
            searchDepth = 1,
            boardEvaluator = evaluator(scoredBoards),
            temperature = 0.0,
        )

        val expected = scoredBoards.maxBy { it.value }.key
        repeat(20) {
            assertEquals(expected, search.selectMove(STARTING_STATE, BLACK_TO_MOVE))
        }
    }

    @Test
    fun `zero temperature does not sample an inferior move from a fail-soft tie`() {
        val board = failSoftTieBoard()
        val search = NegamaxWithAlphaBetaSearch(
            searchDepth = 4,
            boardEvaluator = pieceDifferenceEvaluator,
            temperature = 0.0,
            randomSeed = 0L,
        )

        assertTrue(search.selectMove(board, WHITE_TO_MOVE) in bestBoards(board))
    }

    @Test
    fun `positive temperature softmax uses exact root scores`() {
        val board = failSoftTieBoard()
        val search = NegamaxWithAlphaBetaSearch(
            searchDepth = 4,
            boardEvaluator = pieceDifferenceEvaluator,
            temperature = 0.001,
            randomSeed = 0L,
        )

        assertTrue(search.selectMove(board, WHITE_TO_MOVE) in bestBoards(board))
    }

    @Test
    fun `positive temperature samples reproducibly from multiple moves`() {
        val scoredBoards = scoredStartingMoves()
        val firstSearch = NegamaxWithAlphaBetaSearch(
            searchDepth = 1,
            boardEvaluator = evaluator(scoredBoards),
            temperature = 1.0,
            randomSeed = 42L,
        )
        val secondSearch = NegamaxWithAlphaBetaSearch(
            searchDepth = 1,
            boardEvaluator = evaluator(scoredBoards),
            temperature = 1.0,
            randomSeed = 42L,
        )

        val firstSequence = List(100) { firstSearch.selectMove(STARTING_STATE, BLACK_TO_MOVE) }
        val secondSequence = List(100) { secondSearch.selectMove(STARTING_STATE, BLACK_TO_MOVE) }

        assertEquals(firstSequence, secondSequence)
        assertTrue(firstSequence.toSet().size > 1)
    }

    @Test
    fun `temperature probabilities are invariant to evaluator scale and offset`() {
        val scoredBoards = scoredStartingMoves()
        val transformedScores = scoredBoards.mapValues { (_, score) -> score * 1_000_000.0 + 1_000_000_000.0 }
        val originalSearch = NegamaxWithAlphaBetaSearch(
            searchDepth = 1,
            boardEvaluator = evaluator(scoredBoards),
            temperature = 0.7,
            randomSeed = 99L,
        )
        val transformedSearch = NegamaxWithAlphaBetaSearch(
            searchDepth = 1,
            boardEvaluator = evaluator(transformedScores),
            temperature = 0.7,
            randomSeed = 99L,
        )

        repeat(100) {
            assertEquals(
                originalSearch.selectMove(STARTING_STATE, BLACK_TO_MOVE),
                transformedSearch.selectMove(STARTING_STATE, BLACK_TO_MOVE),
            )
        }
    }

    @Test
    fun `temperature must be finite and non-negative`() {
        val evaluator = evaluator(scoredStartingMoves())

        assertFailsWith<IllegalArgumentException> {
            NegamaxWithAlphaBetaSearch(1, evaluator, temperature = -0.1)
        }
        assertFailsWith<IllegalArgumentException> {
            NegamaxWithAlphaBetaSearch(1, evaluator, temperature = Double.POSITIVE_INFINITY)
        }
    }

    @Test
    fun `position evaluation always returns the score from Blacks perspective`() {
        val blackSearch = NegamaxWithAlphaBetaSearch(
            searchDepth = 0,
            boardEvaluator = pieceDifferenceEvaluator,
        )
        val whiteSearch = NegamaxWithAlphaBetaSearch(
            searchDepth = 0,
            boardEvaluator = pieceDifferenceEvaluator,
        )
        val board = BoardState(
            whitePositions = 134217728L,
            blackPositions = 17695533694976L,
        )

        assertEquals(
            blackSearch.evaluatePosition(board, BLACK_TO_MOVE),
            whiteSearch.evaluatePosition(board, WHITE_TO_MOVE),
        )
    }

    private fun scoredStartingMoves(): Map<BoardState, Double> =
        getNextPossibleMoves(STARTING_STATE, blackToMove = true)
            .mapIndexed { index, move ->
                updateBoardState(STARTING_STATE, blackToMove = true, move) to index.toDouble()
            }
            .toMap()

    private fun evaluator(scores: Map<BoardState, Double>) = object : BoardEvaluator {
        override fun evaluateBoard(board: BoardState, gameIsOver: Boolean?): Double =
            scores.getValue(board)
    }

    private fun failSoftTieBoard() = BoardState(
        whitePositions = 134217728L,
        blackPositions = 17695533694976L,
    )

    private fun bestBoards(board: BoardState) = setOf(
        updateBoardState(board, blackToMove = false, move = 29),
        updateBoardState(board, blackToMove = false, move = 45),
    )

    private val pieceDifferenceEvaluator = object : BoardEvaluator {
        override fun evaluateBoard(board: BoardState, gameIsOver: Boolean?): Double =
            (board.blackPieceCount - board.whitePieceCount).toDouble()
    }
}
