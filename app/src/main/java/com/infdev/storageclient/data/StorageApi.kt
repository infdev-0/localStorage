package com.infdev.storageclient.data

import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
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

    @HTTP(method = "DELETE", path = "files", hasBody = true) // @DELETE cannot carry a @Body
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

    // ---- Documents control: scoped to the server's Documents folder, non-media only ----

    @GET("documents/info")
    suspend fun documentsInfo(@Header("Authorization") bearerToken: String): Response<DocumentsInfo>

    @GET("documents")
    suspend fun listDocuments(
        @Header("Authorization") bearerToken: String,
        @Query("path") path: String = ""
    ): Response<DocumentsResponse>

    @Multipart
    @POST("documents/upload")
    suspend fun uploadDocument(
        @Header("Authorization") bearerToken: String,
        @Query("path") path: String,
        @Part file: MultipartBody.Part
    ): Response<ResponseBody>

    @POST("documents/mkdir")
    suspend fun mkdirDocument(
        @Header("Authorization") bearerToken: String,
        @Body body: MkdirRequest
    ): Response<ResponseBody>

    @HTTP(method = "DELETE", path = "documents", hasBody = true)
    suspend fun deleteDocument(
        @Header("Authorization") bearerToken: String,
        @Body body: DeleteRequest
    ): Response<ResponseBody>

    // ---- Storage quota ----

    @GET("quota")
    suspend fun quota(@Header("Authorization") bearerToken: String): Response<QuotaInfo>

    @PUT("quota")
    suspend fun setQuota(
        @Header("Authorization") bearerToken: String,
        @Body body: QuotaRequest
    ): Response<QuotaInfo>
}
