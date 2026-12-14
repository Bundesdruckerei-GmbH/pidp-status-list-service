/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.web

import com.ninjasquad.springmockk.MockkBean
import de.bdr.statuslist.config.AppConfiguration
import de.bdr.statuslist.config.StatusListPoolConfiguration
import de.bdr.statuslist.data.NoSuchListException
import de.bdr.statuslist.data.ValueChangeForbiddenException
import de.bdr.statuslist.data.ValueOutOfRangeException
import de.bdr.statuslist.service.Reference
import de.bdr.statuslist.service.StatusListService
import de.bdr.statuslist.util.sha256
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers

@WebMvcTest(InternalApiController::class)
class InternalApiControllerTest(@param:Autowired val mockMvc: MockMvc) {
    @MockkBean lateinit var appConfiguration: AppConfiguration
    @MockkBean(relaxed = true) lateinit var statusListService: StatusListService

    private val poolId = "test-pool"
    private val poolId2 = "test-pool2"
    private val apiKey = "9a4cf395-25d6-4a82-8303-4b28a66cef20"
    private val apiKeyHash = sha256(apiKey.toByteArray())

    private fun statusListPoolConfiguration() =
        mockk<StatusListPoolConfiguration> {
            every { this@mockk.apiKeyHashes } returns List(1) { apiKeyHash }
        }

    @Test
    fun `should return references without amount`() {
        every { statusListService.reserve(poolId, 1, null) } returns listOf(Reference("uri", 1))
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()

        mockMvc
            .perform(
                MockMvcRequestBuilders.post("/pools/$poolId/new-references")
                    .header("x-api-key", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(MockMvcResultMatchers.status().isOk)
            .andExpect(MockMvcResultMatchers.content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(MockMvcResultMatchers.jsonPath("$.references[0].uri").value("uri"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.references[0].index").value(1))
    }

    @Test
    fun `should return two references`() {
        val amount = 2
        every { statusListService.reserve(poolId, amount, null) } returns
            listOf(Reference("uri1", 1), Reference("uri2", 2))
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()

        mockMvc
            .perform(
                MockMvcRequestBuilders.post("/pools/$poolId/new-references?amount=$amount")
                    .header("x-api-key", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(MockMvcResultMatchers.status().isOk)
            .andExpect(MockMvcResultMatchers.content().contentType(MediaType.APPLICATION_JSON))
            .andExpect(MockMvcResultMatchers.jsonPath("$.references[0].uri").value("uri1"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.references[0].index").value(1))
            .andExpect(MockMvcResultMatchers.jsonPath("$.references[1].uri").value("uri2"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.references[1].index").value(2))
    }

    @Test
    fun `should update status`() {
        val uri = "uri1"
        every { statusListService.poolId(uri) } returns poolId
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"uri": "$uri",
                        "index": 1,
                        "value": 1}
                    """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isNoContent)
    }

    @Test
    fun `should get bad request on update when uri not exists`() {
        val uri = "uri1"
        every { statusListService.poolId(uri) } throws NoSuchListException(
            "No such list $uri",
            listUri = uri
        )

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"uri": "$uri",
                        "index": 1,
                        "value": 1}
                    """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("NO_SUCH_LIST"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("No such list $uri"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.unknownLists[0]").value(uri))
    }

    @Test
    fun `should batch update status`() {
        val uri = "uri1"
        val uri2 = "uri2"
        every { statusListService.poolId(uri) } returns poolId
        every { statusListService.poolId(uri2) } returns poolId
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/batch-update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                            {
                              "statusListReferences": [
                                {
                                  "uri": "$uri",
                                  "index": 1
                                },
                                {
                                  "uri": "$uri2",
                                  "index": 11
                                }
                              ],
                              "value": 1
                            }
                        """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isNoContent)
    }

    @Test
    fun `should get bad request on batch update with empty references`() {
        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/batch-update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                            {
                              "statusListReferences": [],
                              "value": 1
                            }
                        """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("BAD_REQUEST"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("List is empty.")
            )
    }

    @Test
    fun `should get bad request on batch update when several pool ids`() {
        val uri = "uri1"
        val uri2 = "uri2"
        every { statusListService.poolId(uri) } returns poolId
        every { statusListService.poolId(uri2) } returns poolId2
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()
        every { appConfiguration.statusListPools[poolId2] } returns statusListPoolConfiguration()

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/batch-update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                            {
                              "statusListReferences": [
                                {
                                  "uri": "$uri",
                                  "index": 1
                                },
                                {
                                  "uri": "$uri2",
                                  "index": 11
                                }
                              ],
                              "value": 1
                            }
                        """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("POOL_MISMATCH"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("All references must belong to the same pool")
            )
    }

    @Test
    fun `should get bad request on batch update when pool for uri not exists`() {
        val uri = "uri1"
        every { statusListService.poolId(uri) } returns poolId
        every { appConfiguration.statusListPools[poolId] } throws IllegalArgumentException()

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/batch-update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                            {
                              "statusListReferences": [
                                {
                                  "uri": "$uri",
                                  "index": 1
                                }
                              ],
                              "value": 1
                            }
                        """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("NO_SUCH_LIST"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("No such list")
            )
    }

    @Test
    fun `should get bad request on batch update when uri not exists`() {
        val uri = "uri1"
        every { statusListService.poolId(uri) } throws NoSuchListException(
            "No such list $uri",
            listUri = uri
        )

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/batch-update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                            {
                              "statusListReferences": [
                                {
                                  "uri": "$uri",
                                  "index": 1
                                }
                              ],
                              "value": 1
                            }
                        """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("NO_SUCH_LIST"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("No such list $uri"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.unknownLists[0]").value(uri))
    }

    @Test
    fun `should get bad request on batch update when index out of bounds`() {
        val uri = "uri1"
        every { statusListService.poolId(uri) } returns poolId
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()
        every { statusListService.updateStatuses(any(), 1) } throws IndexOutOfBoundsException()

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/batch-update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                            {
                              "statusListReferences": [
                                {
                                  "uri": "$uri",
                                  "index": -1
                                }
                              ],
                              "value": 1
                            }
                        """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("INDEX_OUT_OF_BOUNDS"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("Index out of bounds (references [ReferenceDTO(uri=uri1, index=-1)])")
            )
    }

    @Test
    fun `should get bad request on batch update when value out of range`() {
        val uri = "uri1"
        every { statusListService.poolId(uri) } returns poolId
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()
        every { statusListService.updateStatuses(any(), 100) } throws ValueOutOfRangeException()

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/batch-update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                            {
                              "statusListReferences": [
                                {
                                  "uri": "$uri",
                                  "index": 1
                                }
                              ],
                              "value": 100
                            }
                        """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("VALUE_OUT_OF_RANGE"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("Value out of range (references [ReferenceDTO(uri=uri1, index=1)], value 100)")
            )
    }

    @Test
    fun `should get bad request on batch update when value change forbidden`() {
        val uri = "uri1"
        every { statusListService.poolId(uri) } returns poolId
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()
        every { statusListService.updateStatuses(any(), 1) } throws ValueChangeForbiddenException()

        mockMvc
            .perform(
                MockMvcRequestBuilders.patch("/status-lists/batch-update")
                    .header("x-api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                            {
                              "statusListReferences": [
                                {
                                  "uri": "$uri",
                                  "index": 1
                                }
                              ],
                              "value": 1
                            }
                        """
                            .trimIndent()
                    )
            )
            .andExpect(MockMvcResultMatchers.status().isForbidden)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("FORBIDDEN"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("Changing the value is forbidden (references [ReferenceDTO(uri=uri1, index=1)])")
            )
    }

    @Test
    fun `should get bad request on less than one reference`() {
        val amount = 0

        mockMvc
            .perform(
                MockMvcRequestBuilders.post("/pools/$poolId/new-references?amount=$amount")
                    .header("x-api-key", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect {
                MockMvcResultMatchers.header().string("Content-Type", "application/problem+json")
            }
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("VALUE_OUT_OF_RANGE"))
            .andExpect(
                MockMvcResultMatchers.jsonPath("message").value("Amount must be greater than 0")
            )
    }

    @Test
    fun `should get bad request on type mismatch`() {
        val amount = "abc"

        mockMvc
            .perform(
                MockMvcRequestBuilders.post("/pools/$poolId/new-references?amount=$amount")
                    .header("x-api-key", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(MockMvcResultMatchers.status().isBadRequest)
            .andExpect(MockMvcResultMatchers.jsonPath("message").isNotEmpty)
    }

    @Test
    fun `should get nothing if pool not exists`() {
        every { appConfiguration.statusListPools[poolId] } returns null

        mockMvc
            .perform(
                MockMvcRequestBuilders.post("/pools/$poolId/new-references")
                    .header("x-api-key", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(MockMvcResultMatchers.status().isNotFound)
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("NO_SUCH_POOL"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("No pool with id $poolId"))
    }

    @Test
    fun `should unauthorized on invalid api-key`() {
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()

        mockMvc
            .perform(
                MockMvcRequestBuilders.post("/pools/$poolId/new-references")
                    .header("x-api-key", "invalid api-key")
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(MockMvcResultMatchers.status().isUnauthorized)
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("UNAUTHORIZED"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("Invalid api key"))
    }

    @Test
    fun `should unauthorized on missing api-key`() {
        every { appConfiguration.statusListPools[poolId] } returns statusListPoolConfiguration()

        mockMvc
            .perform(
                MockMvcRequestBuilders.post("/pools/$poolId/new-references")
                    //                    .header("x-api-key", "invalid api-key")
                    .accept(MediaType.APPLICATION_JSON)
            )
            .andExpect(MockMvcResultMatchers.status().isUnauthorized)
            .andExpect(MockMvcResultMatchers.jsonPath("code").value("UNAUTHORIZED"))
            .andExpect(MockMvcResultMatchers.jsonPath("message").value("Missing api key"))
    }
}
