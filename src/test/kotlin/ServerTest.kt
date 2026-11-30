package com.othelloworld

import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.*

class ServerTest {

    @Test
    fun `new game reports the resolved algorithm and rejects unknown keys`() = testApplication {
        configure()

        val selected = client.post("/api/new-game?algorithm=greedy")
        assertEquals(HttpStatusCode.OK, selected.status)
        assertEquals("greedy", Json.decodeFromString<GameStateResponse>(selected.bodyAsText()).algorithm)
        assertEquals(HttpStatusCode.BadRequest, client.post("/api/new-game?algorithm=unknown").status)
    }

    @Test
    fun `test root endpoint`() = testApplication {
        // loads default configuration
        configure()
        // verify server root returns 200
        assertEquals(HttpStatusCode.OK, client.get("/").status)
    }

}
