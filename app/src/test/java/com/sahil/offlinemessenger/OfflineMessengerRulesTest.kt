package com.sahil.offlinemessenger

import com.sahil.offlinemessenger.bluetooth.BluetoothConnectionState
import com.sahil.offlinemessenger.bluetooth.BluetoothFrame
import com.sahil.offlinemessenger.bluetooth.ReconnectBackoffPolicy
import com.sahil.offlinemessenger.bluetooth.SahilBluetoothCodec
import com.sahil.offlinemessenger.bluetooth.SahilBluetoothProtocol
import com.sahil.offlinemessenger.data.local.DeliveryStatus
import com.sahil.offlinemessenger.data.local.FamilyMemberEntity
import com.sahil.offlinemessenger.data.repository.FamilyMessengerRules
import com.sahil.offlinemessenger.data.repository.IncomingMemberResolution
import com.sahil.offlinemessenger.data.repository.MemberMutationResult
import com.sahil.offlinemessenger.ui.navigation.SahilRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineMessengerRulesTest {

    @Test
    fun familyListRejectsRemovingBelowTwoMembers() {
        val result = FamilyMessengerRules.canRemoveMember(currentCount = 2)
        assertTrue(result is MemberMutationResult.Rejected)
    }

    @Test
    fun familyListRejectsAddingAboveFiveMembers() {
        val result = FamilyMessengerRules.canAddMember(
            currentCount = 5,
            rawName = "Dada",
            existingNames = listOf("Amma", "Papa", "Zara", "Aarav", "Nani")
        )
        assertTrue(result is MemberMutationResult.Rejected)
    }

    @Test
    fun offlineSendNeverPretendsDelivered() {
        val status = FamilyMessengerRules.initialDeliveryStatusForSend(
            transportConnectedToTarget = false,
            bytesFlushedOverSocket = false
        )
        assertEquals(DeliveryStatus.QUEUED_LOCAL_UNDELIVERED, status)
    }

    @Test
    fun rfcommCodecRoundTripsMultilineTextAckHelloAndPingFrames() {
        assertEquals("fa87c0d0-afac-11de-8a39-0800200c9a66", SahilBluetoothProtocol.SERVICE_UUID.toString())

        val textRaw = SahilBluetoothCodec.encodeText(
            packetId = "pkt-1",
            body = "Assalamu Alaikum\nDinner is ready",
            timestampMillis = 123456789L,
            senderName = "Sahil Phone"
        )
        assertFalse(textRaw.contains("\n"))
        val decodedText = SahilBluetoothCodec.decode(textRaw)
        assertTrue(decodedText is BluetoothFrame.Text)
        decodedText as BluetoothFrame.Text
        assertEquals("pkt-1", decodedText.packetId)
        assertEquals("Assalamu Alaikum\nDinner is ready", decodedText.body)
        assertEquals("Sahil Phone", decodedText.senderName)

        val ackDecoded = SahilBluetoothCodec.decode(SahilBluetoothCodec.encodeAck("pkt-1"))
        assertEquals(BluetoothFrame.Ack("pkt-1"), ackDecoded)

        val helloDecoded = SahilBluetoothCodec.decode(SahilBluetoothCodec.encodeHello("Amma Phone"))
        assertEquals(BluetoothFrame.Hello("Amma Phone"), helloDecoded)

        assertEquals(BluetoothFrame.Ping, SahilBluetoothCodec.decode(SahilBluetoothCodec.encodePing()))
        assertEquals(BluetoothFrame.Pong, SahilBluetoothCodec.decode(SahilBluetoothCodec.encodePong()))
    }

    @Test
    fun pairingAndListeningAreNeverTreatedAsActiveMessagingConnection() {
        assertFalse(ReconnectBackoffPolicy.isMessagingConnectionActive(BluetoothConnectionState.Offline))
        assertFalse(ReconnectBackoffPolicy.isMessagingConnectionActive(BluetoothConnectionState.ListeningForFamilyPeers))
        assertFalse(
            ReconnectBackoffPolicy.isMessagingConnectionActive(
                BluetoothConnectionState.Connecting("Amma", "00:11:22:33:44:55")
            )
        )
        assertFalse(
            ReconnectBackoffPolicy.isMessagingConnectionActive(
                BluetoothConnectionState.Reconnecting("Amma", "00:11:22:33:44:55", 1, 4, "retry")
            )
        )
        assertTrue(
            ReconnectBackoffPolicy.isMessagingConnectionActive(
                BluetoothConnectionState.Connected("Amma", "00:11:22:33:44:55")
            )
        )

        val errMsg = ReconnectBackoffPolicy.describeSocketFailure(
            "read failed, socket might closed or timeout, read ret: -1"
        )
        assertTrue(errMsg.contains("read ret: -1"))
        assertTrue(ReconnectBackoffPolicy.delayMillisForAttempt(2) > ReconnectBackoffPolicy.delayMillisForAttempt(1))
    }

    @Test
    fun incomingPacketFromUnlinkedPeerDoesNotDropMessage() {
        val members = listOf(
            FamilyMemberEntity(id = 1L, displayName = "Amma", relationLabel = "Mother", bluetoothAddress = null),
            FamilyMemberEntity(id = 2L, displayName = "Papa", relationLabel = "Father", bluetoothAddress = null)
        )

        val createdResolution = FamilyMessengerRules.resolveIncomingPeerMember(
            members = members,
            senderAddress = "AA:BB:CC:DD:EE:01",
            senderName = "Sahil Pixel",
            selectedMemberId = null
        )
        assertTrue(createdResolution is IncomingMemberResolution.CreatePeerMember)

        val activeSelectedResolution = FamilyMessengerRules.resolveIncomingPeerMember(
            members = members,
            senderAddress = "AA:BB:CC:DD:EE:01",
            senderName = "Sahil Pixel",
            selectedMemberId = 2L
        )
        assertTrue(activeSelectedResolution is IncomingMemberResolution.UseExisting)
        activeSelectedResolution as IncomingMemberResolution.UseExisting
        assertEquals(2L, activeSelectedResolution.member.id)
        assertTrue(activeSelectedResolution.needsAddressBind)
    }

    @Test
    fun navigationLaunchScreenIsHomeAndEachMemberHasDistinctChatRoute() {
        assertEquals(SahilRoutes.HOME, SahilRoutes.INITIAL)
        assertNotEquals(SahilRoutes.BLUETOOTH, SahilRoutes.INITIAL)
        assertEquals("chat/1", SahilRoutes.chatRoute(1L))
        assertEquals("chat/4", SahilRoutes.chatRoute(4L))
        assertNotEquals(SahilRoutes.chatRoute(1L), SahilRoutes.chatRoute(4L))
    }
}
