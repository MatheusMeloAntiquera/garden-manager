package com.matheusantiquera.gardenmanager.data.watering

import com.matheusantiquera.gardenmanager.core.network.ApiError
import com.matheusantiquera.gardenmanager.core.network.ApiJson
import com.matheusantiquera.gardenmanager.core.network.ApiResult
import java.time.LocalDateTime
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class WateringRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var repository: WateringRepository

    private val plantJson = """{"id":"p1","display_name":"Monstrinha"}"""
    private val wateringJson =
        """{"id":"w1","plant":$plantJson,"performed_at":"2026-10-07 08:40:00",""" +
            """"created_at":"2026-10-07T11:40:00Z","updated_at":"2026-10-07T11:40:00Z"}"""
    private val watering = Watering("w1", "p1", "Monstrinha", LocalDateTime.of(2026, 10, 7, 8, 40))

    private fun ok(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        val retrofit = Retrofit.Builder()
            .baseUrl(server.url("/api/v1/"))
            .client(OkHttpClient())
            .addConverterFactory(ApiJson.asConverterFactory("application/json; charset=UTF-8".toMediaType()))
            .build()
        repository = WateringRepository(retrofit.create(WateringApi::class.java))
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `status le a ultima rega de cada planta e as nunca regadas`() = runTest {
        server.enqueue(
            ok(
                """{"data":[{"plant":{"id":"p2","display_name":"Alecrim"},"last_watered_at":null},""" +
                    """{"plant":$plantJson,"last_watered_at":"2026-10-04 08:30:00"}]}""",
            ),
        )

        val status = (repository.status() as ApiResult.Success).value

        assertEquals(
            listOf(
                PlantWateringStatus("p2", "Alecrim", null),
                PlantWateringStatus("p1", "Monstrinha", LocalDateTime.of(2026, 10, 4, 8, 30)),
            ),
            status,
        )
        assertEquals("/api/v1/watering-status", server.takeRequest().url.encodedPath)
    }

    @Test
    fun `history le a pagina so das plantas ativas`() = runTest {
        server.enqueue(ok("""{"data":[$wateringJson],"page":1,"page_size":20,"total":21}"""))

        val page = (repository.history(page = 1) as ApiResult.Success).value

        assertEquals(listOf(watering), page.items)
        assertTrue(page.hasMore)
        val url = server.takeRequest().url
        assertEquals("/api/v1/waterings", url.encodedPath)
        assertEquals("true", url.queryParameter("plant_active"))
        assertEquals("1", url.queryParameter("page"))
        assertEquals("20", url.queryParameter("page_size"))
    }

    @Test
    fun `lastForPlant pede so a rega mais recente da planta`() = runTest {
        server.enqueue(ok("""{"data":[$wateringJson],"page":1,"page_size":1,"total":12}"""))

        assertEquals(watering, (repository.lastForPlant("p1") as ApiResult.Success).value)

        val url = server.takeRequest().url
        assertEquals("/api/v1/plants/p1/waterings", url.encodedPath)
        assertEquals("1", url.queryParameter("page_size"))
    }

    @Test
    fun `lastForPlant de planta nunca regada e nulo`() = runTest {
        server.enqueue(ok("""{"data":[],"page":1,"page_size":1,"total":0}"""))

        assertNull((repository.lastForPlant("p1") as ApiResult.Success).value)
    }

    @Test
    fun `create envia a planta e a data no formato da API`() = runTest {
        server.enqueue(ok(wateringJson, code = 201))

        val created = (repository.create("p1", LocalDateTime.of(2026, 10, 7, 8, 40)) as ApiResult.Success).value

        assertEquals(watering, created)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/waterings", request.url.encodedPath)
        assertEquals("""{"plant_id":"p1","performed_at":"2026-10-07 08:40:00"}""", request.body!!.utf8())
    }

    @Test
    fun `create em planta arquivada devolve o erro da API`() = runTest {
        server.enqueue(ok("""{"error":"planta arquivada"}""", code = 422))

        val result = repository.create("p1", LocalDateTime.of(2026, 10, 7, 8, 40))

        assertEquals(ApiResult.Failure(ApiError.Http(422, "planta arquivada")), result)
    }

    @Test
    fun `createBatch envia as plantas e a data e le as regas criadas`() = runTest {
        server.enqueue(ok("""{"data":[$wateringJson]}""", code = 201))

        val created = (repository.createBatch(listOf("p1", "p2"), LocalDateTime.of(2026, 10, 7, 8, 40)) as ApiResult.Success).value

        assertEquals(listOf(watering), created)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/waterings/batch", request.url.encodedPath)
        assertEquals("""{"plant_ids":["p1","p2"],"performed_at":"2026-10-07 08:40:00"}""", request.body!!.utf8())
    }

    @Test
    fun `update envia so a data pelo id`() = runTest {
        server.enqueue(ok(wateringJson))

        repository.update("w1", LocalDateTime.of(2026, 10, 6, 18, 5))

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/waterings/w1", request.url.encodedPath)
        assertEquals("""{"performed_at":"2026-10-06 18:05:00"}""", request.body!!.utf8())
    }

    @Test
    fun `get le a rega pelo id`() = runTest {
        server.enqueue(ok(wateringJson))

        assertEquals(watering, (repository.get("w1") as ApiResult.Success).value)
        assertEquals("/api/v1/waterings/w1", server.takeRequest().url.encodedPath)
    }

    @Test
    fun `delete aceita 204 e devolve 404 como falha`() = runTest {
        server.enqueue(ok("", code = 204))
        server.enqueue(ok("""{"error":"rega não encontrada"}""", code = 404))

        assertTrue(repository.delete("w1") is ApiResult.Success)
        val failure = repository.delete("w1")
        assertEquals(ApiResult.Failure(ApiError.Http(404, "rega não encontrada")), failure)
        assertEquals("DELETE", server.takeRequest().method)
    }
}
