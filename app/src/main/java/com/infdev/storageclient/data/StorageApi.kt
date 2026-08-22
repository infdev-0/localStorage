package com.infdev.storageclient.data

import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Query

interface StorageApi {

    @GET("health")
    suspend fun health(): Response<HealthResponse>

    @POST("login")
    suspend fun login(@Body body: LoginRequest): Response<LoginResponse>

    @GET("files")
    suspend fun listFiles(
        @Header("Authorization") bearerToken: String,
        @Query("path") path: String = ""
    ): Response<FileListResponse>

    @GET("download")
    suspend fun downloadFile(
        @Header("Authorization") bearerToken: String,
        @Query("path") path: String
    ): Response<ResponseBody>

    @Multipart
    @POST("upload")
    suspend fun uploadFile(
        @Header("Authorization") bearerToken: String,
        @Query("path") path: String,
        @Part file: MultipartBody.Part
    ): Response<okhttp3.ResponseBody>

    @DELETE("files")
    suspend fun deleteFile(
        @Header("Authorization") bearerToken: String,
        @Body body: DeleteRequest
    ): Response<ResponseBody>

    @POST("mkdir")
    suspend fun mkdir(
        @Header("Authorization") bearerToken: String,
        @Body body: MkdirRequest
    ): Response<ResponseBody>

    @POST("move")
    suspend fun move(
        @Header("Authorization") bearerToken: String,
        @Body body: MoveRequest
    ): Response<ResponseBody>

    @POST("copy")
    suspend fun copy(
        @Header("Authorization") bearerToken: String,
        @Body body: CopyRequest
    ): Response<ResponseBody>

    @POST("rename")
    suspend fun rename(
        @Header("Authorization") bearerToken: String,
        @Body body: RenameRequest
    ): Response<ResponseBody>
}
