// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/network/ListenOnlyTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import com.hydraumc.control.contracts.RobotCommandContract
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Listen only: off lets everything through; on lets only the stops and the safe-mode disable go out. */
class ListenOnlyTest {
    @Test
    fun `off lets every command of the contract through`() {
        for (command in RobotCommandContract.ALL) assertTrue(command, ListenOnly.allows(false, command))
    }

    @Test
    fun `on lets only the stops and disable go out`() {
        val allowed = RobotCommandContract.ALL.filter { ListenOnly.allows(true, it) }.toSet()
        assertTrue(allowed == setOf(RobotCommandContract.STOP, RobotCommandContract.JOG_STOP, RobotCommandContract.DISABLE))
    }

    @Test
    fun `the jogStop of a held jog always leaves and its start and heartbeat do not`() {
        assertTrue(ListenOnly.allows(true, RobotCommandContract.JOG_STOP))
        assertFalse(ListenOnly.allows(true, RobotCommandContract.JOG_START))
        assertFalse(ListenOnly.allows(true, RobotCommandContract.JOG_HEARTBEAT))
    }

    @Test
    fun `on refuses motion, play, reset, valves, pumps and anything unknown`() {
        for (command in listOf("jog", "jogStart", "jogHeartbeat", "table", "play", "pause", "reset", "valve", "pump", "tool", "speed", "vision", "enable", "unknown")) {
            assertFalse(command, ListenOnly.allows(true, command))
        }
    }

    @Test
    fun `the controls are dimmed only while listen only is on`() {
        assertTrue(ListenOnly.controlAlpha(false) == 1f)
        assertTrue(ListenOnly.controlAlpha(true) == ListenOnly.DIMMED_ALPHA)
        assertTrue(ListenOnly.DIMMED_ALPHA in 0.2f..0.6f)
    }
}
