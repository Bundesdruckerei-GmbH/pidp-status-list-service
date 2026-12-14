/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.config

import jakarta.servlet.FilterChain
import jakarta.servlet.ServletOutputStream
import jakarta.servlet.WriteListener
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import java.io.ByteArrayOutputStream
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class InternalApiFilterTest {

    private val internalPort = 8081
    private val externalPort = 8080
    private val internalApiPrefixes = listOf("/pools", "/admin")
    private val filter = InternalApiFilter(internalPort, internalApiPrefixes)

    private lateinit var request: HttpServletRequest
    private lateinit var response: HttpServletResponse
    private lateinit var chain: FilterChain
    private lateinit var responseOutput: ByteArrayOutputStream

    @BeforeEach
    fun setUp() {
        request = mock(HttpServletRequest::class.java)
        response = mock(HttpServletResponse::class.java)
        chain = mock(FilterChain::class.java)
        responseOutput = ByteArrayOutputStream()

        `when`(response.outputStream).thenReturn(CapturingServletOutputStream(responseOutput))
    }

    // Helper class to capture output from ServletOutputStream
    class CapturingServletOutputStream(private val stream: ByteArrayOutputStream) : ServletOutputStream() {
        override fun write(b: Int) = stream.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = stream.write(b, off, len)
        override fun isReady(): Boolean = true
        override fun setWriteListener(listener: WriteListener?) {}
    }

    @Test
    fun `should allow internal API on internal port`() {
        `when`(request.requestURI).thenReturn("/pools/list")
        `when`(request.localPort).thenReturn(internalPort)

        filter.doFilter(request, response, chain)

        verify(chain).doFilter(request, response)
        verify(response, never()).status = anyInt()
    }

    @Test
    fun `should allow internal API with encoded characters on internal port`() {
        `when`(request.requestURI).thenReturn("/%70ools/list")
        `when`(request.localPort).thenReturn(internalPort)

        filter.doFilter(request, response, chain)

        verify(chain).doFilter(request, response)
    }

    @Test
    fun `should deny internal API on external port`() {
        `when`(request.requestURI).thenReturn("/pools/list")
        `when`(request.localPort).thenReturn(externalPort)

        filter.doFilter(request, response, chain)

        verify(chain, never()).doFilter(any(), any())
        verify(response).status = 400
        assertTrue(responseOutput.toString().contains("Bad Request"))
    }

    @Test
    fun `should deny internal API with encoded characters on external port`() {
        `when`(request.requestURI).thenReturn("/%70ools/list")
        `when`(request.localPort).thenReturn(externalPort)

        filter.doFilter(request, response, chain)

        verify(chain, never()).doFilter(any(), any())
        verify(response).status = 400
        assertTrue(responseOutput.toString().contains("Bad Request"))
    }

    @Test
    fun `should deny uppercase internal API paths on internal port`() {
        `when`(request.requestURI).thenReturn("/POOLS/list")
        `when`(request.localPort).thenReturn(internalPort)

        filter.doFilter(request, response, chain)

        verify(chain, never()).doFilter(any(), any())
        verify(response).status = 400
        assertTrue(responseOutput.toString().contains("Bad Request"))
    }

    @Test
    fun `should deny uppercase encoded internal API paths on internal port`() {
        `when`(request.requestURI).thenReturn("/%50OOLS/list")
        `when`(request.localPort).thenReturn(internalPort)

        filter.doFilter(request, response, chain)

        verify(chain, never()).doFilter(any(), any())
        verify(response).status = 400
        assertTrue(responseOutput.toString().contains("Bad Request"))
    }

    @Test
    fun `should allow external API on external port`() {
        `when`(request.requestURI).thenReturn("/public/info")
        `when`(request.localPort).thenReturn(externalPort)

        filter.doFilter(request, response, chain)

        verify(chain).doFilter(request, response)
    }

    @Test
    fun `should deny external API on internal port`() {
        `when`(request.requestURI).thenReturn("/public/info")
        `when`(request.localPort).thenReturn(internalPort)

        filter.doFilter(request, response, chain)

        verify(chain, never()).doFilter(any(), any())
        verify(response).status = 400
        assertTrue(responseOutput.toString().contains("Bad Request"))
    }
}
