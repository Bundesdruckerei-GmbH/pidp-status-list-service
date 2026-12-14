/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.config

import jakarta.servlet.Filter
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletRequest
import jakarta.servlet.ServletResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.net.URLDecoder
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType

class InternalApiFilter(val internalPort: Int, val internalApiPrefixes: List<String>) : Filter {
    private val BAD_REQUEST =
        """
       {"code":${HttpStatus.BAD_REQUEST.value()},"error":true,"errorMessage":"${HttpStatus.BAD_REQUEST.reasonPhrase}"}
    """
            .toByteArray(Charsets.UTF_8)
    private val log = LoggerFactory.getLogger(InternalApiFilter::class.java)

    override fun doFilter(
        servletRequest: ServletRequest,
        servletResponse: ServletResponse,
        filterChain: FilterChain,
    ) {
        val request = servletRequest as HttpServletRequest
        val decodedUri = URLDecoder.decode(request.requestURI, Charsets.UTF_8.name())
        val isInternalApi = internalApiPrefixes.any { decodedUri.startsWith(it) }
        val isInternalPort = servletRequest.localPort == internalPort

        if (isInternalApi xor isInternalPort) {
            val response = servletResponse as HttpServletResponse
            log.warn(
                "Deny the request {} on port {}",
                request.requestURI,
                request.localPort,
            )
            response.status = HttpStatus.BAD_REQUEST.value()
            response.contentType = MediaType.APPLICATION_JSON_VALUE
            response.outputStream.write(BAD_REQUEST)
            response.flushBuffer()
        } else {
            filterChain.doFilter(servletRequest, servletResponse)
        }
    }
}
