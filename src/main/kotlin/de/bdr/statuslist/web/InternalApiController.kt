/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.web

import de.bdr.statuslist.config.AppConfiguration
import de.bdr.statuslist.config.StatusListPoolConfiguration
import de.bdr.statuslist.data.NoSuchListException
import de.bdr.statuslist.data.ValueChangeForbiddenException
import de.bdr.statuslist.data.ValueOutOfRangeException
import de.bdr.statuslist.service.PrefetchBufferUnderflowException
import de.bdr.statuslist.service.Reference
import de.bdr.statuslist.service.StatusListService
import de.bdr.statuslist.util.sha256
import de.bdr.statuslist.web.api.DefaultInternalApi
import de.bdr.statuslist.web.api.model.BatchUpdateStatusRequestDTO
import de.bdr.statuslist.web.api.model.ErrorResponse
import de.bdr.statuslist.web.api.model.ReferenceDTO
import de.bdr.statuslist.web.api.model.ReferencesDTO
import de.bdr.statuslist.web.api.model.UpdateStatusRequestDTO
import java.time.OffsetDateTime
import org.springframework.http.HttpStatus.BAD_REQUEST
import org.springframework.http.HttpStatus.FORBIDDEN
import org.springframework.http.HttpStatus.NOT_FOUND
import org.springframework.http.HttpStatus.TOO_MANY_REQUESTS
import org.springframework.http.HttpStatus.UNAUTHORIZED
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

private const val NO_SUCH_LIST_MSG = "No such list"

@RestController
class InternalApiController(
    private val config: AppConfiguration,
    private val service: StatusListService,
) : DefaultInternalApi {

    override fun newReferences(
        @PathVariable(value = "id") id: String,
        @RequestParam(defaultValue = "1", required = false, value = "amount") amount: Int,
        @RequestParam(required = false, value = "expiration") expiration: OffsetDateTime?,
        @RequestHeader(required = false, value = "X-Api-Key") xApiKey: String?,
    ): ResponseEntity<ReferencesDTO> {
        check(amount > 0) {
            throw ErrorResponseException(
                BAD_REQUEST,
                ErrorResponse(ErrorCode.VALUE_OUT_OF_RANGE.name, "Amount must be greater than 0"),
            )
        }
        val poolConfig = config(id)

        authenticate(poolConfig, xApiKey)

        try {
            return ResponseEntity.ok()
                .body(ReferencesDTO(service.reserve(id, amount, expiration?.toInstant()).map { ReferenceDTO(it.uri, it.index) }))
        } catch (_: PrefetchBufferUnderflowException) {
            throw ErrorResponseException(
                TOO_MANY_REQUESTS,
                ErrorResponse(
                    ErrorCode.RATE_LIMIT_REACHED.name,
                    "Too many indices requested from pool $id",
                ),
            )
        }
    }

    override fun updateStatus(
        @RequestBody updateStatusRequestDTO: UpdateStatusRequestDTO,
        @RequestHeader(required = false, value = "X-Api-Key") xApiKey: String?,
    ): ResponseEntity<Unit> {
        try {
            val poolConfig = config(service.poolId(updateStatusRequestDTO.uri))
            authenticate(poolConfig, xApiKey)
        } catch (e: RuntimeException) {
            when (e) {
                is IllegalStateException,
                is IllegalArgumentException ->
                    throw ErrorResponseException(
                        BAD_REQUEST,
                        ErrorResponse(ErrorCode.NO_SUCH_LIST.name, e.message ?: NO_SUCH_LIST_MSG, listOf(updateStatusRequestDTO.uri)),
                    )
                else -> throw e
            }
        }

        try {
            service.updateStatus(
                updateStatusRequestDTO.uri,
                updateStatusRequestDTO.index,
                updateStatusRequestDTO.value,
            )
            return ResponseEntity.noContent().build()
        } catch (_: IndexOutOfBoundsException) {
            throw ErrorResponseException(
                BAD_REQUEST,
                ErrorResponse(
                    ErrorCode.INDEX_OUT_OF_BOUNDS.name,
                    "Index out of bounds (uri=${updateStatusRequestDTO.uri}, index=${updateStatusRequestDTO.index})",
                ),
            )
        } catch (_: ValueOutOfRangeException) {
            throw ErrorResponseException(
                BAD_REQUEST,
                ErrorResponse(
                    ErrorCode.VALUE_OUT_OF_RANGE.name,
                    "Value out of range (uri=${updateStatusRequestDTO.uri}, value=${updateStatusRequestDTO.value})",
                ),
            )
        } catch (_: ValueChangeForbiddenException) {
            throw ErrorResponseException(
                FORBIDDEN,
                ErrorResponse(
                    ErrorCode.FORBIDDEN.name,
                    "Changing the value is forbidden (uri=${updateStatusRequestDTO.uri}, value=${updateStatusRequestDTO.value})",
                ),
            )
        }
    }

    override fun batchUpdateStatus(
        @RequestBody batchUpdateStatusRequestDTO: BatchUpdateStatusRequestDTO,
        @RequestHeader(required = false, value = "X-Api-Key") xApiKey: String?,
    ): ResponseEntity<Unit> {
        try {
            val poolConfig = config(batchUpdateStatusRequestDTO.statusListReferences.map { ref -> service.poolId(ref.uri) })
            authenticate(poolConfig, xApiKey)
        } catch (e: RuntimeException) {
            when (e) {
                is NoSuchListException ->
                    throw ErrorResponseException(
                        BAD_REQUEST,
                        ErrorResponse(ErrorCode.NO_SUCH_LIST.name, e.message ?: NO_SUCH_LIST_MSG, listOf(e.listUri ?: ""))
                )
                is IllegalStateException,
                is IllegalArgumentException ->
                    throw ErrorResponseException(
                        BAD_REQUEST,
                        ErrorResponse(ErrorCode.NO_SUCH_LIST.name, e.message ?: NO_SUCH_LIST_MSG),
                    )
                else -> throw e
            }
        }

        try {
            service.updateStatuses(batchUpdateStatusRequestDTO.statusListReferences.map {
                Reference(
                    it.uri,
                    it.index
                )
            },
                batchUpdateStatusRequestDTO.value,
            )
            return ResponseEntity.noContent().build()
        } catch (_: IndexOutOfBoundsException) {
            throw ErrorResponseException(
                BAD_REQUEST,
                ErrorResponse(
                    ErrorCode.INDEX_OUT_OF_BOUNDS.name,
                    "Index out of bounds (references ${batchUpdateStatusRequestDTO.statusListReferences})",
                ),
            )
        } catch (_: ValueOutOfRangeException) {
            throw ErrorResponseException(
                BAD_REQUEST,
                ErrorResponse(
                    ErrorCode.VALUE_OUT_OF_RANGE.name,
                    "Value out of range (references ${batchUpdateStatusRequestDTO.statusListReferences}, value ${batchUpdateStatusRequestDTO.value})",
                ),
            )
        } catch (_: ValueChangeForbiddenException) {
            throw ErrorResponseException(
                FORBIDDEN,
                ErrorResponse(
                    ErrorCode.FORBIDDEN.name,
                    "Changing the value is forbidden (references ${batchUpdateStatusRequestDTO.statusListReferences})",
                ),
            )
        }
    }
    private fun config(poolId: String) =
        config.statusListPools[poolId]
            ?: throw ErrorResponseException(
                NOT_FOUND,
                ErrorResponse(ErrorCode.NO_SUCH_POOL.name, "No pool with id $poolId"),
            )

    private fun config(poolIds: List<String>): StatusListPoolConfiguration {
        val firstId = poolIds.first()
        if (poolIds.any { it != firstId }) {
            throw ErrorResponseException(
                BAD_REQUEST,
                ErrorResponse(ErrorCode.POOL_MISMATCH.name, "All references must belong to the same pool"),
            )
        }

        return config(firstId)
    }

    private fun authenticate(poolConfig: StatusListPoolConfiguration, apiKey: String?) {
        if (apiKey == null) {
            throw ErrorResponseException(
                UNAUTHORIZED,
                ErrorResponse(ErrorCode.UNAUTHORIZED.name, "Missing api key"),
            )
        }
        if (!poolConfig.apiKeyHashes.contains(sha256(apiKey.toByteArray()))) {
            throw ErrorResponseException(
                UNAUTHORIZED,
                ErrorResponse(ErrorCode.UNAUTHORIZED.name, "Invalid api key"),
            )
        }
    }
}
