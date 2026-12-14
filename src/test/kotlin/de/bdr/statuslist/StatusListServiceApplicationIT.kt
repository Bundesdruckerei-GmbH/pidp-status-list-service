/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist

import COSE.OneKey
import assertk.all
import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThanOrEqualTo
import assertk.assertions.isNotEmpty
import assertk.assertions.isNotEqualTo
import assertk.assertions.isNotNull
import assertk.assertions.startsWith
import assertk.fail
import com.fasterxml.jackson.annotation.JsonProperty
import com.nimbusds.jose.crypto.ECDSAVerifier
import com.nimbusds.jwt.SignedJWT
import com.upokecenter.cbor.CBORObject
import de.bdr.statuslist.config.AppConfiguration
import de.bdr.statuslist.data.PostgreSqlStorage
import de.bdr.statuslist.data.Storage
import de.bdr.statuslist.service.StatusList
import de.bdr.statuslist.service.TokenFormat
import de.bdr.statuslist.service.signing.Pkcs12StatusListSigner
import de.bdr.statuslist.test.utils.StatusListCwt.hasAggregationUri
import de.bdr.statuslist.test.utils.StatusListCwt.hasBeenIssuedInThePast
import de.bdr.statuslist.test.utils.StatusListCwt.hasIssuer
import de.bdr.statuslist.test.utils.StatusListCwt.hasStatusList
import de.bdr.statuslist.test.utils.StatusListCwt.hasStatusListJwtTyp
import de.bdr.statuslist.test.utils.StatusListCwt.hasStatusListUri
import de.bdr.statuslist.test.utils.StatusListCwt.isNotExpired
import de.bdr.statuslist.test.utils.StatusListCwt.verifiesWith
import de.bdr.statuslist.test.utils.StatusListJwt.hasAggregationUri
import de.bdr.statuslist.test.utils.StatusListJwt.hasBeenIssuedInThePast
import de.bdr.statuslist.test.utils.StatusListJwt.hasIssuer
import de.bdr.statuslist.test.utils.StatusListJwt.hasStatusList
import de.bdr.statuslist.test.utils.StatusListJwt.hasStatusListJwtTyp
import de.bdr.statuslist.test.utils.StatusListJwt.hasStatusListUri
import de.bdr.statuslist.test.utils.StatusListJwt.isNotExpired
import de.bdr.statuslist.test.utils.StatusListJwt.verifiesWith
import de.bdr.statuslist.test.utils.sign1MessageAndClaims
import de.bdr.statuslist.web.api.model.ReferenceDTO
import de.bdr.statuslist.web.api.model.ReferencesDTO
import de.bdr.statuslist.web.api.model.UpdateStatusRequestDTO
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import org.awaitility.kotlin.await
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.io.DefaultResourceLoader
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.client.RestTestClient

private const val BITS_PER_BYTE = 8

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["spring.profiles.include=docker"],
)
@AutoConfigureRestTestClient
class StatusListServiceApplicationIT(
    @param:Value("\${oid4vc.issuer.signer.pkcs12.keystore}") private val keystore: String,
    @param:Value("\${oid4vc.issuer.signer.pkcs12.password}") private val password: String,
    @param:Value("\${app.public-url}") private val publicUrl: String,
    @param:Autowired val restClient: RestTestClient,
    @param:Autowired private val storage: Storage,
    @param:Autowired private val appConfiguration: AppConfiguration,
) {
    private val apiKey = "9a4cf395-25d6-4a82-8303-4b28a66cef20"
    private val verifier: ECDSAVerifier
    private val oneKey: OneKey

    init {
        val str = DefaultResourceLoader().getResource(keystore).inputStream
        val eck = Pkcs12StatusListSigner(str, password).jwk.toECKey()
        this.verifier = ECDSAVerifier(eck)
        this.oneKey = OneKey(eck.toPublicKey(), null)
    }

    @Test fun contextLoads() {}

    @Nested
    inner class SingleBitList(
        @param:Value("\${app.status-list-pools.verified-email.issuer}")
        private val issuerUri: String
    ) {
        private val listIdentifier = "verified-email"
        private val listSize = 128
        private val bits = 1

        private fun isPostgresStorage(): Boolean =
            storage is PostgreSqlStorage

        @Test
        fun `should get reference, get status-list and get aggregation`() {
            val reference = postForReference(listIdentifier)
            val listResponse = getStatusList(reference, TokenFormat.JWT, String::class.java)
            val token = SignedJWT.parse(listResponse)

            val slClaim = token.jwtClaimsSet.getJSONObjectClaim("status_list")
            val aggregationUri = slClaim["aggregation_uri"].toString()

            val aggregation = getAggregation(aggregationUri)

            with(aggregation) {
                assertThat(statusList).isNotEmpty()
                assertThat(statusList).contains(reference.uri)
            }
        }

        @Test
        fun `should get some references`() {
            val count = 10

            val referenceList =
                restClient.post()
                    .uri("/pools/$listIdentifier/new-references?amount=$count")
                    .header("x-api-key", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .exchange()
                    .expectStatus().isOk()
                    .expectBody(ReferencesDTO::class.java)
                    .returnResult()
                    .responseBody

            assertThat(referenceList).isNotNull()
            assertThat(referenceList?.references?.size).isEqualTo(count)

            (0..<count).forEach {
                assertThat(referenceList?.references?.get(it)?.uri)
                    .isNotNull()
                    .startsWith(publicUrl)

                assertThat(referenceList?.references?.get(it)?.index)
                    .isNotNull()
                    .isGreaterThanOrEqualTo(0)
            }

            assertThat(referenceList?.references?.last()?.index)
                .isNotEqualTo(referenceList?.references?.first()?.index)
        }

        @Test
        fun `should get valid distinct status-list as jwt`() {
            val reference = postForReference(listIdentifier)
            val listResponse = getStatusList(reference, TokenFormat.JWT, String::class.java)
            val token = SignedJWT.parse(listResponse)

            assertThat(token).all {
                hasIssuer(issuerUri)
                hasStatusListJwtTyp()
                hasStatusListUri()
                hasBeenIssuedInThePast()
                isNotExpired()
                hasAggregationUri("$publicUrl/aggregation/$listIdentifier")
                hasStatusList(
                    withSize = listSize / BITS_PER_BYTE,
                    withBits = bits
                )
                verifiesWith(verifier)
            }
        }

        @Test
        fun `should get valid distinct status-list as cwt`() {
            val reference = postForReference(listIdentifier)
            val listResponse = getStatusList(reference, TokenFormat.CWT, ByteArray::class.java)
            val token = CBORObject.DecodeFromBytes(listResponse)

            assertThat(token).transform { it.sign1MessageAndClaims }.all {
                hasIssuer(issuerUri)
                hasStatusListJwtTyp()
                hasStatusListUri()
                hasBeenIssuedInThePast()
                isNotExpired()
                hasAggregationUri("$publicUrl/aggregation/$listIdentifier")
                hasStatusList(
                    withSize = listSize / BITS_PER_BYTE,
                    withBits = bits
                )
                verifiesWith(oneKey)
            }
        }

        @Test
        fun `should update status and poll status-list until new status is applied`() {
            val reference = postForReference(listIdentifier)
            val newStatus = 1
            updateStatus(reference, newStatus)

            await
                .atMost(10, TimeUnit.SECONDS)
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted {
                    val listResponse = getStatusList(reference, TokenFormat.JWT, String::class.java)
                    val token = SignedJWT.parse(listResponse)
                    val statusList = getStatusList(token)
                    val bitString =
                        statusList.list[reference.index / BITS_PER_BYTE].toBitString()
                    val indexBit = BITS_PER_BYTE - reference.index % BITS_PER_BYTE - 1

                    assertThat(bitString[indexBit]).isEqualTo(newStatus.digitToChar())
                }
        }

        @Test
        fun `should batch update status and poll status-list until new status is applied`() {
            val references = postForReferences(listIdentifier, 3)
            val newStatus = 1
            batchUpdateStatus(references, newStatus)

            await
                .atMost(10, TimeUnit.SECONDS)
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted {
                    val statusList = fetchStatusList(references.first())
                    references.forEach { reference ->
                        val bitString =
                            statusList.list[reference.index / BITS_PER_BYTE].toBitString()
                        val indexBit = BITS_PER_BYTE - reference.index % BITS_PER_BYTE - 1

                        assertThat(bitString[indexBit]).isEqualTo(newStatus.digitToChar())
                    }
                }
        }

        @Test
        fun `should store expiration at least as long as default list lifetime`() {
            assumeTrue(isPostgresStorage()) { "Test only runs for PostgreSqlStorage" }

            val poolConfig = appConfiguration.statusListPools[listIdentifier]
                ?: fail("No config for pool $listIdentifier")
            val before = Instant.now()

            val reference = postForReference(listIdentifier)

            val expectedLower = before
                .plus(poolConfig.defaultCredentialLifetime)
                .plus(poolConfig.tokenExpirationRetentionPeriod)

            assertThat(storedExpiration(reference)).isGreaterThanOrEqualTo(expectedLower)
        }

        @Test
        fun `should store expiration at least as long as given expiration plus retention period`() {
            assumeTrue(isPostgresStorage()) { "Test only runs for PostgreSqlStorage" }

            val poolConfig = appConfiguration.statusListPools[listIdentifier]
                ?: fail("No config for pool $listIdentifier")
            val defaultListLifetime = poolConfig.defaultCredentialLifetime
            val givenExpiration = Instant.now().plus(defaultListLifetime).plus(Duration.ofDays(2))

            val reference = postForReference(listIdentifier, givenExpiration)

            val expectedLower =
                givenExpiration.plus(poolConfig.tokenExpirationRetentionPeriod).truncatedTo(ChronoUnit.MICROS)

            assertThat(storedExpiration(reference)).isGreaterThanOrEqualTo(expectedLower)
        }
    }

    @Nested
    inner class MultiBitList {
        private val listIdentifier = "subscriptions-email"
        private val listSize = 128
        private val bits = 4

        @Test
        fun `should get valid distinct status-list as jwt`() {
            val reference = postForReference(listIdentifier)
            val listResponse = getStatusList(reference, TokenFormat.JWT, String::class.java)
            val token = SignedJWT.parse(listResponse)

            assertThat(token).all {
                hasStatusList(
                    withSize = listSize * bits / BITS_PER_BYTE,
                    withBits = bits
                )
                hasAggregationUri("$publicUrl/aggregation/$listIdentifier")
            }
        }

        @Test
        fun `should update status and poll status-list until new status is applied`() {
            val reference = postForReference(listIdentifier)
            val newStatus = 5
            val newStatusBitString = "0101"
            updateStatus(reference, newStatus)

            await
                .atMost(5, TimeUnit.SECONDS)
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted {
                    val listResponse = getStatusList(reference, TokenFormat.JWT, String::class.java)
                    val token = SignedJWT.parse(listResponse)
                    val statusList = getStatusList(token)
                    val bitString =
                        statusList.list[reference.index * bits / BITS_PER_BYTE].toBitString()
                    val indexBit = BITS_PER_BYTE - reference.index * bits % BITS_PER_BYTE
                    val bitSubstring = bitString.substring(indexBit - bits, indexBit)

                    assertThat(bitSubstring).isEqualTo(newStatusBitString)
                }
        }

        @Test
        fun `should batch update status and poll status-list until new status is applied`() {
            val references = postForReferences(listIdentifier, 4)
            val newStatus = 5
            val newStatusBitString = "0101"
            batchUpdateStatus(references, newStatus)

            await
                .atMost(5, TimeUnit.SECONDS)
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted {
                    val statusList = fetchStatusList(references.first())
                    references.forEach { reference ->
                        val bitString =
                            statusList.list[reference.index * bits / BITS_PER_BYTE].toBitString()
                        val indexBit = BITS_PER_BYTE - reference.index * bits % BITS_PER_BYTE
                        val bitSubstring = bitString.substring(indexBit - bits, indexBit)

                        assertThat(bitSubstring).isEqualTo(newStatusBitString)
                    }
                }
        }
    }

    private fun postForReference(
        listIdentifier: String,
        expiration: Instant? = null,
    ): ReferenceDTO {
        val uriBuilder = StringBuilder("/pools/$listIdentifier/new-references")
        if (expiration != null) {
            uriBuilder.append("?expiration=${OffsetDateTime.ofInstant(expiration, ZoneOffset.UTC)}")
        }

        val referenceResponse =
            restClient.post()
                .uri(uriBuilder.toString())
                .header("X-Api-Key", apiKey)
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus().isOk()
                .expectBody(ReferencesDTO::class.java)
                .returnResult()
                .responseBody

        assertThat(referenceResponse?.references).isNotNull()

        with(referenceResponse?.references!!.first()) {
            assertThat(uri).startsWith(publicUrl)
            assertThat(index).isGreaterThanOrEqualTo(0)
        }

        return referenceResponse.references.first()
    }

    private fun postForReferences(
        listIdentifier: String,
        count: Int,
    ): List<ReferenceDTO> {
        val referenceResponse =
            restClient.post()
                .uri("/pools/$listIdentifier/new-references?amount=$count")
                .header("X-Api-Key", apiKey)
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus().isOk()
                .expectBody(ReferencesDTO::class.java)
                .returnResult()
                .responseBody

        assertThat(referenceResponse?.references).isNotNull()

        with(referenceResponse?.references!!) {
            assertThat(size).isEqualTo(count)

            forEach {
                assertThat(it.uri).startsWith(publicUrl)
                assertThat(it.index).isGreaterThanOrEqualTo(0)
            }
        }

        return referenceResponse.references
    }

    private fun storedExpiration(reference: ReferenceDTO): Instant {
        return storage
            .newListOf(reference.uri)
            .config(allowCache = false)
            .expiration
            ?: fail("Expected list for ${reference.uri} to have an expiration set")
    }

    private fun updateStatus(reference: ReferenceDTO, value: Int) {
        val updateRequest = UpdateStatusRequestDTO(
            reference.uri,
            reference.index,
            value,
        )

        restClient.patch()
            .uri("/status-lists/update")
            .header("X-Api-Key", apiKey)
            .contentType(MediaType.APPLICATION_JSON)
            .body(updateRequest)
            .exchange()
            .expectStatus().isNoContent()
            .expectBody().isEmpty()
    }

    private fun batchUpdateStatus(
        references: List<ReferenceDTO>,
        value: Int,
    ) {
        val body = buildString {
            append("{")
            append("\"statusListReferences\":[")
            references.joinTo(this, ",") { ref ->
                "{\"uri\":\"${ref.uri}\",\"index\":${ref.index}}"
            }
            append("]")
            append(",\"value\":$value")
            append("}")
        }

        restClient.patch()
            .uri("/status-lists/batch-update")
            .header("X-Api-Key", apiKey)
            .contentType(MediaType.APPLICATION_JSON)
            .body(body)
            .exchange()
            .expectStatus().isNoContent()
            .expectBody().isEmpty()
    }

    private fun fetchStatusList(reference: ReferenceDTO): StatusList {
        val listResponse = getStatusList(reference, TokenFormat.JWT, String::class.java)
        val token = SignedJWT.parse(listResponse)
        return getStatusList(token)
    }

    private fun <T : Any> getStatusList(
        reference: ReferenceDTO,
        tokenFormat: TokenFormat,
        responseFormat: Class<T>,
    ): T {
        val listUri = reference.uri.removePrefix(publicUrl)

        val listResponse =
            restClient.get()
                .uri(listUri)
                .accept(tokenFormat.mediaType)
                .exchange()
                .expectStatus().isOk()
                .expectBody(responseFormat)
                .returnResult()
                .responseBody

        assertThat(listResponse).isNotNull()

        return listResponse ?: error("null response")
    }

    private fun getAggregation(aggregationUri: String): Aggregation {
        val aggregation =
            restClient.get()
                .uri(aggregationUri.removePrefix(publicUrl))
                .accept(MediaType.APPLICATION_JSON)
                .exchange()
                .expectStatus().isOk()
                .expectBody(Aggregation::class.java)
                .returnResult()
                .responseBody

        assertThat(aggregation).isNotNull()

        return aggregation ?: error("null response")
    }
}

private fun Byte.toBitString(): String {
    return this.toUByte().toString(2).padStart(BITS_PER_BYTE, '0')
}

private fun getStatusList(signedJWT: SignedJWT): StatusList {
    val slClaim = signedJWT.jwtClaimsSet.claims["status_list"] as? Map<*, *>
        ?: fail("A signed JWT that has a status_list claim of type object (kotlin Map) but had none")
    val lBits = slClaim["bits"] as? Long
        ?: fail("A signed JWT that has a status_list.bits claim of type Long but had ${slClaim["bits"]}")
    val bits = lBits.toInt()
    val lst = slClaim["lst"] as? String
        ?: fail("A signed JWT that has a status_list.lst claim of type String but had ${slClaim["lst"]}")
    return try {
        StatusList.fromEncoded(bits, lst)
    } catch (e: Throwable) {
        fail("A signed JWT that has a status_list.lst claim that can be parsed and deflated to a byte array but that failed.", null, null, e)
    }
}

data class Aggregation(@param:JsonProperty("status_lists") val statusList: List<String>)
