/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.config

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.web.servlet.client.RestTestClient

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
    properties = ["spring.profiles.include=docker,api-port"],
)
@AutoConfigureRestTestClient
class InternalApiConfigurationIT(
    @param:Autowired val restClient: RestTestClient,
) {
    private val apiKey = "9a4cf395-25d6-4a82-8303-4b28a66cef20"
    private val listIdentifier = "verified-email"

    @Test
    fun `should not get reference on default port`() {
        restClient.post()
            .uri("/pools/$listIdentifier/new-references")
            .header("x-api-key", apiKey)
            .exchange()
            .expectStatus().isBadRequest()
    }
}
