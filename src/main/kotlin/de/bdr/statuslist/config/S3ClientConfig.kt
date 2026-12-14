/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.config

import java.net.URI
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.s3.S3Client

@Configuration
@ConditionalOnProperty("app.token-repository-type", havingValue = "s3")
class S3ClientConfig(config: AppConfiguration) {
    private val s3ClientConfig = requireNotNull(config.s3Client)

    fun bucketName(): String = s3ClientConfig.bucketName

    @Bean
    fun s3client(): S3Client {
        val credentials = AwsBasicCredentials.create(s3ClientConfig.accessKey, s3ClientConfig.secretKey)
        return S3Client.builder()
            .endpointOverride(URI.create(s3ClientConfig.endpoint))
            .credentialsProvider(StaticCredentialsProvider.create(credentials))
            .region(Region.EU_CENTRAL_1)
            .serviceConfiguration { it.pathStyleAccessEnabled(true).build() }
            .build()
    }
}
