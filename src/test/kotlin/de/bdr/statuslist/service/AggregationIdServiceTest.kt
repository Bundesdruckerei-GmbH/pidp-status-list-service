/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.service

import assertk.assertThat
import assertk.assertions.isEqualTo
import de.bdr.statuslist.config.AppConfiguration
import de.bdr.statuslist.config.RedisConnectionConfiguration
import de.bdr.statuslist.config.StatusListPoolConfiguration
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import java.time.Duration
import org.junit.jupiter.api.Test

class AggregationIdServiceTest {

    @MockK val redisConnectionConfiguration: RedisConnectionConfiguration = mockk()

    private fun statusListPoolConfiguration(aggregationId: String) =
        mockk<StatusListPoolConfiguration> {
            every { this@mockk.aggregationId } returns aggregationId
        }

    private val appConfiguration =
        AppConfiguration(
            publicUrl = "http://localhost:8080",
            storageDirectory = "status-lists",
            cacheDuration = Duration.parse("PT24H"),
            statusListPools =
                mapOf(
                    "pool_id-1" to statusListPoolConfiguration("aggregationId-1"),
                    "pool_id-2" to statusListPoolConfiguration("aggregationId-2"),
                ),
            redis = redisConnectionConfiguration,
        )

    private val service = AggregationIdService(appConfiguration)

    @Test
    fun `should return pool id by given aggregation id`() {
        assertThat(service.poolIdByAggregationId("aggregationId-1")).isEqualTo("pool_id-1")
        assertThat(service.poolIdByAggregationId("aggregationId-2")).isEqualTo("pool_id-2")
    }

    @Test
    fun `should return aggregation id by given pool id`() {
        assertThat(service.aggregationIdByPoolId("pool_id-1")).isEqualTo("aggregationId-1")
        assertThat(service.aggregationIdByPoolId("pool_id-2")).isEqualTo("aggregationId-2")
    }
}
