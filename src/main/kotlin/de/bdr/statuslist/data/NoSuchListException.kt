/*
 * Copyright 2024-2026 Bundesdruckerei GmbH
 * For the license see the accompanying file LICENSE.MD.
 */
package de.bdr.statuslist.data

import java.util.UUID

class NoSuchListException(message: String, val id: UUID? = null, val listUri: String? = null) : IllegalStateException(message)
