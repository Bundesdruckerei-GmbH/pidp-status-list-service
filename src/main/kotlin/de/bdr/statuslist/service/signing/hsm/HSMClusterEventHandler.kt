/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.service.signing.hsm

import CryptoServerAPI.CryptoServerCluster
import org.slf4j.Logger
import org.slf4j.LoggerFactory

class HSMClusterEventHandler : CryptoServerCluster.EventHandler {
    private val log: Logger = LoggerFactory.getLogger(HSMClusterEventHandler::class.java)

    /**
     * Called when the status of an HSM in the cluster changes.
     *
     * @param device The HSM device address (e.g. "TCP:288@127.0.0.1")
     * @param state  The new status code of the device (e.g. 0 for Closed, 1 for Open and 2 for Active)
     */
    override fun stateChanged(device: String?, state: Int) {
        log.info("HSM device {} state changed to {}", device, state)

        if (state == CryptoServerCluster.DeviceState.Closed.intValue()) {
            log.warn("HSM device {} is offline!", device)
        }
    }

    /**
     * Called when a connection or operational error occurs on an HSM.
     *
     * @param device    The affected HSM device
     * @param errorCode The numerical Utimaco error code
     * @param errorMsg  The error message as text
     * @param details   Additional details or stack trace information regarding the error
     */
    override fun errorOccurred(
        device: String?,
        errorCode: Int,
        errorMsg: String?,
        details: String?
    ) {
        log.error(
            "HSM device {} error ({}) occurred: {} (details: {})",
            device,
            Integer.toHexString(errorCode),
            errorMsg,
            details,
        )
    }
}
