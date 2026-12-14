package com.sahil.offlinemessenger

import com.sahil.offlinemessenger.data.local.DeliveryStatus
import com.sahil.offlinemessenger.data.repository.FamilyMessengerRules
import com.sahil.offlinemessenger.data.repository.MemberMutationResult
import org.junit.Assert.assertEquals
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
}
