package com.example.data.firebase

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.DeckEntity
import com.example.data.local.Flashcard
import com.example.data.repository.StudyRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GoogleAuthHelperTest {

    @Test
    fun webClientIdValidationRejectsInvalidAndAcceptsGoogleOAuthDomain() {
        assertFalse(isValidGoogleWebClientId(null))
        assertFalse(isValidGoogleWebClientId(""))
        assertFalse(isValidGoogleWebClientId("   "))
        assertFalse(isValidGoogleWebClientId("YOUR_WEB_CLIENT_ID.apps.googleusercontent.com"))
        assertFalse(isValidGoogleWebClientId("not-a-google-client-id"))
        assertTrue(isValidGoogleWebClientId("123456789012-abcdefg123456.apps.googleusercontent.com"))
    }

    @Test
    fun hashedNonceIsDeterministic64CharHexAndUniquePerRawInput() {
        val h1 = generateHashedNonce("nonce-a")
        val h2 = generateHashedNonce("nonce-a")
        val h3 = generateHashedNonce("nonce-b")
        assertEquals(64, h1.length)
        assertTrue(h1.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
    }

    @Test
    fun guestDecksAndCardsMigrateCleanlyOnGoogleSignIn() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val guestUid = StudyRepository.LOCAL_GUEST_USER_ID
            val cloudUid = "firebase_uid_12345"

            db.deckDao().upsertDeck(
                DeckEntity(
                    id = "deck_local_1",
                    userId = guestUid,
                    title = "Biochemistry",
                    subject = "Biology",
                    description = "Offline study notes",
                    sourceType = "NOTES",
                    accentIndex = 0,
                    cardCount = 1,
                    masteredCount = 0,
                    updatedAtMillis = 1000L
                )
            )
            db.flashcardDao().upsertCard(
                Flashcard(
                    id = "card_local_1",
                    userId = guestUid,
                    deckId = "deck_local_1",
                    cardType = "CONCEPT_EXPLAIN",
                    question = "What does ATP synthase do?",
                    answer = "Phosphorylates ADP into ATP using a proton gradient.",
                    explanation = "Chemiosmosis",
                    hint = "Inner mitochondrial membrane",
                    optionsJson = "[]",
                    correctOptionIndex = -1,
                    studyProgress = 0,
                    easeFactor = 2.5,
                    intervalDays = 1,
                    repetitions = 0,
                    dueAtMillis = 1000L,
                    lastReviewDate = 0L,
                    pendingSync = false
                )
            )

            val repo = StudyRepository(
                appContext = context,
                db = null,
                localDb = db,
                auth = null,
                ownerUserId = cloudUid
            )
            val (movedDecks, movedCards) = repo.migrateGuestDataToCloudUser(cloudUid)
            assertEquals(1, movedDecks)
            assertEquals(1, movedCards)

            val guestDecks = db.deckDao().observeDecks(guestUid).first()
            val cloudDecks = db.deckDao().observeDecks(cloudUid).first()
            val cloudCards = db.flashcardDao().observeAllCards(cloudUid).first()

            assertTrue(guestDecks.isEmpty())
            assertEquals(1, cloudDecks.size)
            assertEquals("Biochemistry", cloudDecks.first().title)
            assertEquals(1, cloudCards.size)
            assertTrue("Migrated card must be flagged pendingSync for Firestore upload", cloudCards.first().pendingSync)
        } finally {
            db.close()
        }
    }
}
