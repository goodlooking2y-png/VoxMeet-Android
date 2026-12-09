package com.rakib.voxmeet

import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

data class VoxMeetProfile(
    val uid: String = "",
    val numericId: String = "",
    val name: String = "",
    val gender: String = "",
    val photoUrl: String = "",
    val bio: String = ""
)

data class VoxMeetMessage(
    val id: String = "",
    val senderUid: String = "",
    val text: String = "",
    val createdAt: Long = 0L
)

data class VoxMeetChatSummary(
    val chatId: String = "",
    val peerUid: String = "",
    val peerName: String = "",
    val lastMessage: String = "",
    val updatedAt: Long = 0L
)

/** Firebase Realtime Database data layer. Numeric IDs are reserved transactionally. */
class VoxMeetDatabase(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    private val root = FirebaseDatabase.getInstance(DATABASE_URL).reference

    private fun requireUid(): String =
        auth.currentUser?.uid ?: error("Please sign in before using VoxMeet.")

    suspend fun createOrLoadProfile(
        name: String,
        gender: String = "",
        photoUrl: String = "",
        bio: String = ""
    ): VoxMeetProfile {
        val uid = requireUid()
        val profileRef = root.child("publicProfiles").child(uid)
        val existing = profileRef.get().await()
        val savedId = existing.child("numericId").getValue(String::class.java)
            ?: existing.child("numericId").getValue(Long::class.java)?.toString()
        val numericId = savedId ?: reserveNumericId(uid)

        val profile = VoxMeetProfile(
            uid = uid,
            numericId = numericId,
            name = name.trim().ifBlank {
                existing.child("name").getValue(String::class.java)
                    ?: auth.currentUser?.displayName.orEmpty()
            },
            gender = gender.ifBlank { existing.child("gender").getValue(String::class.java).orEmpty() },
            photoUrl = photoUrl.ifBlank {
                existing.child("photoUrl").getValue(String::class.java)
                    ?: auth.currentUser?.photoUrl?.toString().orEmpty()
            },
            bio = bio.ifBlank { existing.child("bio").getValue(String::class.java).orEmpty() }
        )
        profileRef.setValue(profile.toMap()).await()
        return profile
    }

    suspend fun getMyProfile(): VoxMeetProfile? {
        val uid = requireUid()
        return root.child("publicProfiles").child(uid).get().await().toProfile(uid)
    }

    suspend fun updatePhotoUrl(photoUrl: String) {
        val uid = requireUid()
        root.child("publicProfiles").child(uid).child("photoUrl").setValue(photoUrl).await()
    }

    suspend fun findProfileByNumericId(numericId: String): VoxMeetProfile? {
        val cleanId = numericId.trim()
        if (cleanId.isEmpty() || cleanId.any { !it.isDigit() }) return null
        val uid = root.child("userIds").child(cleanId).get().await()
            .getValue(String::class.java) ?: return null
        return root.child("publicProfiles").child(uid).get().await().toProfile(uid)
    }

    suspend fun findProfileByUid(uid: String): VoxMeetProfile? {
        if (uid.isBlank()) return null
        return root.child("publicProfiles").child(uid).get().await().toProfile(uid)
    }

    suspend fun isFollowing(targetUid: String): Boolean {
        val uid = requireUid()
        if (uid == targetUid) return false
        return root.child("following").child(uid).child(targetUid).get().await().exists()
    }

    suspend fun follow(target: VoxMeetProfile) {
        val uid = requireUid()
        require(uid != target.uid) { "You cannot follow your own profile." }
        require(target.uid.isNotBlank()) { "Invalid profile." }
        if (root.child("following").child(uid).child(target.uid).get().await().exists()) return

        val notificationId = root.child("notifications").child(target.uid).push().key
            ?: error("Could not create notification ID.")
        val followingRef = root.child("following").child(uid).child(target.uid)
        val followerRef = root.child("followers").child(target.uid).child(uid)
        followingRef.setValue(true).await()
        try {
            followerRef.setValue(true).await()
            root.child("notifications").child(target.uid).child(notificationId).setValue(
                mapOf(
                    "senderUid" to uid,
                    "type" to "follow",
                    "createdAt" to System.currentTimeMillis(),
                    "read" to false
                )
            ).await()
        } catch (error: Exception) {
            try { followerRef.removeValue().await() } catch (_: Exception) { }
            try { followingRef.removeValue().await() } catch (_: Exception) { }
            throw error
        }
    }

    suspend fun unfollow(targetUid: String) {
        val uid = requireUid()
        require(uid != targetUid) { "You cannot unfollow yourself." }
        val followingRef = root.child("following").child(uid).child(targetUid)
        val followerRef = root.child("followers").child(targetUid).child(uid)
        followerRef.removeValue().await()
        try {
            followingRef.removeValue().await()
        } catch (error: Exception) {
            try { followerRef.setValue(true).await() } catch (_: Exception) { }
            throw error
        }
    }

    suspend fun getFollowerCount(uid: String): Int =
        root.child("followers").child(uid).get().await().childrenCount.toInt()

    suspend fun getFollowingCount(uid: String): Int =
        root.child("following").child(uid).get().await().childrenCount.toInt()

    suspend fun getFollowNotifications(): List<Map<String, Any?>> {
        val uid = requireUid()
        val snapshot = root.child("notifications").child(uid).get().await()
        return snapshot.children.mapNotNull { child ->
            if (child.child("type").getValue(String::class.java) != "follow") return@mapNotNull null
            mapOf(
                "id" to child.key,
                "senderUid" to child.child("senderUid").getValue(String::class.java),
                "createdAt" to child.child("createdAt").getValue(Long::class.java),
                "read" to child.child("read").getValue(Boolean::class.java)
            )
        }.sortedByDescending { it["createdAt"] as? Long ?: 0L }
    }


    suspend fun openConversation(peer: VoxMeetProfile): String {
        val uid = requireUid()
        require(peer.uid.isNotBlank() && peer.uid != uid) { "নিজের সঙ্গে চ্যাট শুরু করা যাবে না।" }
        val chatId = listOf(uid, peer.uid).sorted().joinToString("_")
        val conversationRef = root.child("conversations").child(chatId)
        // Do not read a not-yet-created conversation: database rules correctly deny
        // reads until the caller is already listed as a participant. Try the
        // one-time create first; if it already exists, verify membership by reading it.
        try {
            conversationRef.setValue(
                mapOf(
                    "participants" to mapOf(uid to true, peer.uid to true),
                    "createdAt" to System.currentTimeMillis()
                )
            ).await()
        } catch (createError: Exception) {
            val existing = try {
                conversationRef.get().await()
            } catch (_: Exception) {
                throw createError
            }
            if (!existing.exists()) throw createError
        }
        val membership = conversationRef.child("participants").get().await()
        require(membership.child(uid).getValue(Boolean::class.java) == true &&
            membership.child(peer.uid).getValue(Boolean::class.java) == true) {
            "এই কথোপকথনের সদস্যপদ যাচাই করা যায়নি।"
        }
        val now = System.currentTimeMillis()
        root.child("userChats").child(uid).child(chatId).setValue(
            mapOf("peerUid" to peer.uid, "peerName" to peer.name, "lastMessage" to "", "updatedAt" to now)
        ).await()
        root.child("userChats").child(peer.uid).child(chatId).setValue(
            mapOf("peerUid" to uid, "peerName" to (auth.currentUser?.displayName ?: "VoxMeet User"), "lastMessage" to "", "updatedAt" to now)
        ).await()
        return chatId
    }

    suspend fun getMyChats(): List<VoxMeetChatSummary> {
        val uid = requireUid()
        return root.child("userChats").child(uid).get().await().children.mapNotNull { child ->
            val peerUid = child.child("peerUid").getValue(String::class.java) ?: return@mapNotNull null
            VoxMeetChatSummary(
                chatId = child.key.orEmpty(),
                peerUid = peerUid,
                peerName = child.child("peerName").getValue(String::class.java).orEmpty(),
                lastMessage = child.child("lastMessage").getValue(String::class.java).orEmpty(),
                updatedAt = child.child("updatedAt").getValue(Long::class.java) ?: 0L
            )
        }.sortedByDescending { it.updatedAt }
    }

    suspend fun getMessages(chatId: String): List<VoxMeetMessage> {
        val uid = requireUid()
        val allowed = root.child("conversations").child(chatId).child("participants").child(uid).get().await()
            .getValue(Boolean::class.java) == true
        require(allowed) { "এই কথোপকথনে প্রবেশের অনুমতি নেই।" }
        return root.child("messages").child(chatId).get().await().children.mapNotNull { child ->
            VoxMeetMessage(
                id = child.key.orEmpty(),
                senderUid = child.child("senderUid").getValue(String::class.java).orEmpty(),
                text = child.child("text").getValue(String::class.java).orEmpty(),
                createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
            )
        }.sortedBy { it.createdAt }
    }

    fun observeMessages(chatId: String): Flow<List<VoxMeetMessage>> = callbackFlow {
        val uid = requireUid()
        val ref = root.child("messages").child(chatId)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val items = snapshot.children.mapNotNull { child ->
                    VoxMeetMessage(
                        id = child.key.orEmpty(),
                        senderUid = child.child("senderUid").getValue(String::class.java).orEmpty(),
                        text = child.child("text").getValue(String::class.java).orEmpty(),
                        createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
                    )
                }.sortedBy { it.createdAt }
                trySend(items)
            }
            override fun onCancelled(error: DatabaseError) {
                close(error.toException())
            }
        }
        ref.addValueEventListener(listener)
        awaitClose { ref.removeEventListener(listener) }
    }

    suspend fun sendMessage(chat: VoxMeetChatSummary, message: String) {
        val uid = requireUid()
        val clean = message.trim()
        require(clean.isNotEmpty() && clean.length <= 2000) { "মেসেজ ১-২০০০ অক্ষরের মধ্যে হতে হবে।" }
        val member = root.child("conversations").child(chat.chatId).child("participants").child(uid)
            .get().await().getValue(Boolean::class.java) == true
        require(member) { "এই কথোপকথনে প্রবেশের অনুমতি নেই।" }
        val now = System.currentTimeMillis()
        val messageRef = root.child("messages").child(chat.chatId).push()
        messageRef.setValue(mapOf("senderUid" to uid, "text" to clean, "createdAt" to now)).await()
        root.child("userChats").child(uid).child(chat.chatId).setValue(
            mapOf("peerUid" to chat.peerUid, "peerName" to chat.peerName, "lastMessage" to clean, "updatedAt" to now)
        ).await()
        root.child("userChats").child(chat.peerUid).child(chat.chatId).setValue(
            mapOf("peerUid" to uid, "peerName" to (auth.currentUser?.displayName ?: "VoxMeet User"), "lastMessage" to clean, "updatedAt" to now)
        ).await()
    }

    private suspend fun reserveNumericId(uid: String): String {
        repeat(30) {
            val candidate = Random.nextInt(10_000_000, 100_000_000).toString()
            if (root.child("userIds").child(candidate).reserveFor(uid)) return candidate
        }
        error("Could not allocate a unique User ID. Please try again.")
    }

    private suspend fun DatabaseReference.reserveFor(uid: String): Boolean =
        suspendCancellableCoroutine { continuation ->
            runTransaction(object : Transaction.Handler {
                override fun doTransaction(currentData: MutableData): Transaction.Result {
                    val current = currentData.getValue(String::class.java)
                    return if (current == null || current == uid) {
                        currentData.value = uid
                        Transaction.success(currentData)
                    } else Transaction.abort()
                }

                override fun onComplete(error: DatabaseError?, committed: Boolean, currentData: DataSnapshot?) {
                    if (!continuation.isActive) return
                    if (error != null) continuation.resumeWithException(error.toException())
                    else continuation.resume(committed && currentData?.getValue(String::class.java) == uid)
                }
            }, false)
        }

    private fun VoxMeetProfile.toMap(): Map<String, Any> = mapOf(
        "uid" to uid, "numericId" to numericId, "name" to name,
        "gender" to gender, "photoUrl" to photoUrl, "bio" to bio
    )

    private fun DataSnapshot.toProfile(uid: String): VoxMeetProfile? {
        if (!exists()) return null
        return VoxMeetProfile(
            uid = uid,
            numericId = child("numericId").getValue(String::class.java)
                ?: child("numericId").getValue(Long::class.java)?.toString().orEmpty(),
            name = child("name").getValue(String::class.java).orEmpty(),
            gender = child("gender").getValue(String::class.java).orEmpty(),
            photoUrl = child("photoUrl").getValue(String::class.java).orEmpty(),
            bio = child("bio").getValue(String::class.java).orEmpty()
        )
    }

    private suspend fun <T> Task<T>.await(): T =
        suspendCancellableCoroutine { continuation ->
            addOnCompleteListener { task ->
                if (!continuation.isActive) return@addOnCompleteListener
                if (task.isSuccessful) {
                    @Suppress("UNCHECKED_CAST")
                    continuation.resume(task.result as T)
                } else {
                    continuation.resumeWithException(
                        task.exception ?: IllegalStateException("Firebase request failed.")
                    )
                }
            }
        }

    companion object {
        const val DATABASE_URL =
            "https://voxmeet-a4332-default-rtdb.asia-southeast1.firebasedatabase.app"
    }
}
