package com.matheusantiquera.gardenmanager.data.watering

import com.matheusantiquera.gardenmanager.core.network.PageResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** Rotas de rega. Todas exigem o access token. */
interface WateringApi {
    /**
     * Regas do usuário, da mais recente à mais antiga. [plantActive] restringe a plantas ativas (true) ou
     * arquivadas (false), e nulo traz as duas.
     */
    @GET("waterings")
    suspend fun waterings(
        @Query("plant_active") plantActive: Boolean?,
        @Query("page") page: Int,
        @Query("page_size") pageSize: Int,
    ): PageResponse<WateringResponse>

    /** Regas da planta, da mais recente à mais antiga. */
    @GET("plants/{id}/waterings")
    suspend fun plantWaterings(
        @Path("id") plantId: String,
        @Query("page") page: Int,
        @Query("page_size") pageSize: Int,
    ): PageResponse<WateringResponse>

    /**
     * Última rega de cada planta ativa, sem paginação: primeiro as nunca regadas, depois da rega mais
     * antiga à mais recente.
     */
    @GET("watering-status")
    suspend fun status(): WateringStatusListResponse

    @GET("waterings/{id}")
    suspend fun watering(@Path("id") id: String): WateringResponse

    @POST("waterings")
    suspend fun create(@Body body: CreateWateringRequest): WateringResponse

    /** A mesma rega para várias plantas, tudo ou nada: as regas criadas voltam na ordem de plant_ids. */
    @POST("waterings/batch")
    suspend fun createBatch(@Body body: CreateWateringBatchRequest): WateringBatchResponse

    @PUT("waterings/{id}")
    suspend fun update(@Path("id") id: String, @Body body: UpdateWateringRequest): WateringResponse

    @DELETE("waterings/{id}")
    suspend fun delete(@Path("id") id: String): Response<Unit>
}
