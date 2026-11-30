package com.othelloworld.engine

import com.othelloworld.engine.algorithms.Greedy
import com.othelloworld.engine.algorithms.NegamaxSearch
import com.othelloworld.engine.algorithms.NegamaxWithAlphaBetaSearch
import com.othelloworld.engine.algorithms.RandomSelection
import com.othelloworld.engine.evaluation.v1.V1BoardEvaluator
import com.othelloworld.engine.evaluation.v2.V2BoardEvaluator
import com.othelloworld.engine.evaluation.v3.V3BoardEvaluator
import kotlin.random.Random

object EngineFactory {
    fun create(
        algorithm: String,
        searchDepth: Int?,
        evaluatorVersion: String = "v1",
        weightsPath: String? = null,
    ): Engine {
        val evaluator = when (evaluatorVersion) {
            "v1" -> V1BoardEvaluator()
            "v2" -> V2BoardEvaluator(requireWeightsPath(weightsPath, evaluatorVersion))
            "v3" -> V3BoardEvaluator(requireWeightsPath(weightsPath, evaluatorVersion))
            else -> throw IllegalArgumentException("Unknown evaluator version: $evaluatorVersion")
        }
        val moveSelection = when (algorithm) {
            NegamaxSearch.NAME -> NegamaxSearch(
                requireNotNull(searchDepth) { "negamax requires a search depth" },
                evaluator,
            )
            NegamaxWithAlphaBetaSearch.NAME -> NegamaxWithAlphaBetaSearch(searchDepth, evaluator)
            Greedy.NAME -> Greedy()
            RandomSelection.NAME -> RandomSelection()
            else -> throw IllegalArgumentException(
                "Unknown algorithm '$algorithm'. Use negamax, negamax-alpha-beta, greedy, or random."
            )
        }
        return Engine(moveSelection)
    }

    private fun requireWeightsPath(path: String?, evaluatorVersion: String): String {
        require(!path.isNullOrBlank()) { "Evaluator $evaluatorVersion requires a weights path" }
        return path
    }
}
