/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.service

import de.bdr.statuslist.config.S3ClientConfig
import java.time.Instant
import java.util.UUID
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.GetObjectAttributesRequest
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectResponse
import software.amazon.awssdk.services.s3.model.NoSuchKeyException
import software.amazon.awssdk.services.s3.model.ObjectAttributes
import software.amazon.awssdk.services.s3.model.PutObjectRequest

@Component
@ConditionalOnProperty("app.token-repository-type", havingValue = "s3")
class S3BasedStatusListTokenRepository(private val s3Client: S3Client, s3ClientConfig: S3ClientConfig) : StatusListTokenRepository {

    companion object {
        private const val METADATA_KEY_PREFIX = "metadata"
    }

    private val bucketName = s3ClientConfig.bucketName()

    init {
        val buckets = s3Client.listBuckets().buckets().map { it.name() }
        check(buckets.contains(bucketName)) { "S3-Storage does not contain a bucket $bucketName" }
    }

    override fun metadata(listId: UUID): ListStorageMetadata {
        val request = GetObjectRequest.builder()
            .bucket(bucketName)
            .key("${METADATA_KEY_PREFIX}/${listId}")
            .build()
        return try {
            s3Client.getObject(request).use { stream ->
                val data = stream.readAllBytes()
                ListStorageMetadata.parse(String(data))
            }
        } catch (_: NoSuchKeyException) {
            ListStorageMetadata(listId, 0, Instant.now())
        }
    }

    override fun storeMetadata(metadata: ListStorageMetadata) {
        val request = PutObjectRequest.builder()
            .bucket(bucketName)
            .key("${METADATA_KEY_PREFIX}/${metadata.listId}")
            .contentType("application/json")
            .build()
        s3Client.putObject(request, RequestBody.fromString(metadata.serialize()))
    }

    override fun store(
        listId: UUID,
        tokenFormat: TokenFormat,
        serialized: ByteArray
    ) {
        val request = PutObjectRequest.builder()
            .bucket(bucketName)
            .key(tokenFormat.name.lowercase() + "/" + listId.toString())
            .contentType(tokenFormat.mediaType.toString())
            .build()
        s3Client.putObject(request, RequestBody.fromBytes(serialized))
    }

    override fun load(
        listId: UUID,
        tokenFormat: TokenFormat
    ): TokenData? {
        val request = GetObjectRequest.builder()
            .bucket(bucketName)
            .key(tokenFormat.name.lowercase() + "/" + listId.toString())
            .build()
        return try {
            val data: ByteArray
            val response: GetObjectResponse
            s3Client.getObject(request).use { stream ->
                    response = stream.response()
                    data = stream.readAllBytes()
            }
            TokenData(data, response.lastModified())
        } catch (_: NoSuchKeyException) {
            null
        }
    }

    override fun lastModified(
        listId: UUID,
        tokenFormat: TokenFormat
    ): Instant {
        val attributesRequest = GetObjectAttributesRequest.builder()
            .bucket(bucketName)
            .key(tokenFormat.name.lowercase() + "/" + listId.toString())
            .objectAttributes(ObjectAttributes.OBJECT_PARTS)
            .build()
        val attributesResponse = s3Client.getObjectAttributes(attributesRequest)
        return attributesResponse.lastModified()
    }
}
