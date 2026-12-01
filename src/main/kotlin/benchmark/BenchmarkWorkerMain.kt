package com.othelloworld.benchmark

import com.othelloworld.engine.BoardState
import com.othelloworld.engine.EngineFactory
import com.othelloworld.engine.GameStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.milliseconds

internal const val WORKER_READY = "othello-benchmark-worker-v1"

@Serializable
internal data class MoveRequest(
    val id: Long,
    val blackPositions: Long,
    val whitePositions: Long,
    val status: String,
    val timeBudgetMillis: Long?,
)

@Serializable
internal data class MoveResponse(val id: Long, val square: Int)

fun main(args: Array<String>) {
    require(args.size == 4) { "Expected: <algorithm> <evaluator> <depth or empty> <weights path>" }
    val engine = EngineFactory.create(
        algorithm = args[0],
        evaluatorVersion = args[1],
        searchDepth = args[2].takeIf(String::isNotEmpty)?.toInt(),
        weightsPath = args[3],
    )

    val output = System.out.bufferedWriter(Charsets.UTF_8)
    fun send(line: String) {
        output.write(line)
        output.newLine()
        output.flush()
    }

    send(WORKER_READY)
    System.`in`.bufferedReader(Charsets.UTF_8).forEachLine { line ->
        val request = Json.decodeFromString<MoveRequest>(line)
        val board = BoardState(whitePositions = request.whitePositions, blackPositions = request.blackPositions)
        val status = GameStatus.valueOf(request.status)
        val (updatedBoard) = engine.makeEngineMove(board, status, request.timeBudgetMillis?.milliseconds)
        val occupied = board.blackPositions or board.whitePositions
        val updatedOccupied = updatedBoard.blackPositions or updatedBoard.whitePositions
        val added = updatedOccupied and occupied.inv()
        check(added.countOneBits() == 1 && (updatedOccupied and occupied) == occupied) {
            "Expected exactly one new occupied square for request ${request.id}"
        }
        send(Json.encodeToString(MoveResponse(request.id, added.countTrailingZeroBits())))
    }
}
