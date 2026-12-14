/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.service.signing.hsm

import CryptoServerAPI.CryptoServerCluster
import io.mockk.mockk
import io.mockk.verify
import java.lang.reflect.Field
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Isolated
import org.slf4j.Logger

@Isolated
class HSMClusterEventHandlerTest {

    private val eventHandler = HSMClusterEventHandler()
    private val mockLog = mockk<Logger>(relaxed = true)

    init {
        // Inject the mock logger using reflection since it's private and created via LoggerFactory
        val logField: Field = HSMClusterEventHandler::class.java.getDeclaredField("log")
        logField.isAccessible = true
        logField.set(eventHandler, mockLog)
    }

    @Test
    fun `stateChanged should log info for any state change`() {
        val device = "TCP:288@127.0.0.1"
        val activeState = CryptoServerCluster.DeviceState.Active.intValue()

        eventHandler.stateChanged(device, activeState)

        verify {
            mockLog.info("HSM device {} state changed to {}", device, activeState)
        }
    }

    @Test
    fun `stateChanged should log warn when state is Closed`() {
        val device = "TCP:288@127.0.0.1"
        val closedState = CryptoServerCluster.DeviceState.Closed.intValue()

        eventHandler.stateChanged(device, closedState)

        verify {
            mockLog.info("HSM device {} state changed to {}", device, closedState)
            mockLog.warn("HSM device {} is offline!", device)
        }
    }

    @Test
    fun `errorOccurred should log error with hex error code`() {
        val device = "TCP:288@127.0.0.1"
        val errorCode = 0x1234
        val errorMsg = "Connection lost"
        val details = "Network timeout"

        eventHandler.errorOccurred(device, errorCode, errorMsg, details)

        verify {
            mockLog.error(
                "HSM device {} error ({}) occurred: {} (details: {})",
                device,
                "1234",
                errorMsg,
                details,
            )
        }
    }
}
