package com.rakib.voxmeet

import android.Manifest
import android.content.Intent
import android.content.Context
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.net.Uri
import com.google.firebase.auth.UserProfileChangeRequest
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.firebase.auth.FirebaseAuth
import coil.compose.AsyncImage
import kotlinx.coroutines.tasks.await

private val Ink = Color(0xFF061126)
private val Panel = Color(0xFF0B1B38)
private val Panel2 = Color(0xFF102A50)
private val Pink = Color(0xFF4EA1FF)
private val Violet = Color(0xFF1769D2)
private val Aqua = Color(0xFF8CCBFF)
private val Muted = Color(0xFFAFC4DF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { VoxMeetAuthGate { VoxMeetApp() } }
    }
}

data class VoiceRoom(val title: String, val topic: String, val people: Int, val host: String, val tag: String)

@Composable
fun VoxMeetApp() {
    var selectedTab by remember { mutableIntStateOf(0) }
    var activeRoom by remember { mutableStateOf<VoiceRoom?>(null) }
    var micOn by remember { mutableStateOf(false) }
    var audioConnected by remember { mutableStateOf(false) }
    var audioStatus by remember { mutableStateOf("রুমে ঢুকলে অডিও সংযোগ হবে") }
    var showCreate by remember { mutableStateOf(false) }
    var showExitConfirmation by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val auth = remember { FirebaseAuth.getInstance() }
    val profileDatabase = remember { VoxMeetDatabase(auth) }
    val profileCache = remember(context) { context.getSharedPreferences("voxmeet_profile_cache", Context.MODE_PRIVATE) }
    var roomDisplayName by remember {
        mutableStateOf(
            profileCache.getString("profile_name", null)?.takeIf { it.isNotBlank() }
                ?: auth.currentUser?.displayName?.takeIf { it.isNotBlank() }
                ?: auth.currentUser?.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
                ?: "VoxMeet User"
        )
    }
    LaunchedEffect(auth.currentUser?.uid) {
        try {
            val savedProfile = profileDatabase.getMyProfile()
            val savedName = savedProfile?.name?.trim().orEmpty()
            if (savedName.isNotBlank()) {
                roomDisplayName = savedName
                profileCache.edit().putString("profile_name", savedName).apply()
                val user = auth.currentUser
                if (user != null && user.displayName != savedName) {
                    runCatching {
                        user.updateProfile(
                            UserProfileChangeRequest.Builder().setDisplayName(savedName).build()
                        ).await()
                    }
                }
            }
        } catch (_: Exception) {
            // Keep the cached/auth name so opening a room does not wait on a failed profile request.
        }
    }
    val audioManager = remember { LiveKitAudioManager(context) }
    val roomParticipants by audioManager.participants.collectAsState()
    val roomMessages by audioManager.messages.collectAsState()
    val scope = rememberCoroutineScope()

    val rooms = remember {
        mutableStateListOf(
            VoiceRoom("আজকের আড্ডা", "বন্ধুত্ব • গল্প • পরিচয়", 128, "Rakib", "বাংলা"),
            VoiceRoom("গান ও কবিতা", "গান, কবিতা এবং ভালো লাগা", 86, "Sami", "Music"),
            VoiceRoom("প্রবাস জীবনের গল্প", "সৌদি আরব ও প্রবাসের অভিজ্ঞতা", 264, "Nayeem", "Community"),
            VoiceRoom("রাত জাগা বন্ধুরা", "চলো একটু কথা বলি", 57, "Arif", "Chill")
        )
    }

    val connectToRoom: (VoiceRoom) -> Unit = { selectedRoom ->
        scope.launch {
            try {
                audioStatus = "LiveKit-এ সংযোগ হচ্ছে..."
                val stableRoomName = "voxmeet-room-${selectedRoom.title.hashCode().toUInt().toString(16)}"
                val participantName = roomDisplayName.trim().ifBlank {
                    auth.currentUser?.email?.substringBefore("@")?.takeIf { it.isNotBlank() } ?: "VoxMeet User"
                }
                audioManager.joinRoom(stableRoomName, participantName)
                audioManager.setMicrophoneEnabled(false)
                audioConnected = true
                audioStatus = "অডিও সংযুক্ত • মাইক বন্ধ"
            } catch (error: Exception) {
                audioConnected = false
                audioStatus = "অডিও সংযোগ হয়নি: ${error.message ?: "আবার চেষ্টা করুন"}"
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val selectedRoom = activeRoom
        if (granted && selectedRoom != null) {
            connectToRoom(selectedRoom)
        } else if (!granted) {
            audioStatus = "অডিও চালাতে মাইক্রোফোন অনুমতি প্রয়োজন"
        }
    }

    LaunchedEffect(activeRoom) {
        if (activeRoom != null) {
            micOn = false
            audioConnected = false
            audioStatus = "মাইক্রোফোন অনুমতি যাচাই হচ্ছে..."
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                connectToRoom(activeRoom!!)
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    fun leaveActiveRoom() {
        scope.launch {
            try {
                audioManager.leaveRoom()
            } catch (_: Exception) {
                // Keep the UI responsive even if the network has already disconnected.
            }
            audioConnected = false
            micOn = false
            audioStatus = "রুম থেকে বের হয়েছেন"
            activeRoom = null
        }
    }

    BackHandler {
        when {
            showExitConfirmation -> showExitConfirmation = false
            showCreate -> showCreate = false
            activeRoom != null -> leaveActiveRoom()
            selectedTab != 0 -> selectedTab = 0
            else -> showExitConfirmation = true
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Violet, secondary = Pink, background = Ink, surface = Panel)) {
        Surface(Modifier.fillMaxSize(), color = Ink) {
            if (activeRoom != null) {
                RoomScreen(
                    activeRoom!!,
                    micOn,
                    audioConnected,
                    audioStatus,
                    roomParticipants,
                    roomMessages,
                    onSendChat = { message ->
                        scope.launch {
                            try {
                                audioManager.sendChat(message)
                            } catch (error: Exception) {
                                audioStatus = "মেসেজ পাঠানো যায়নি: ${error.message ?: "আবার চেষ্টা করুন"}"
                            }
                        }
                    },
                    onMic = {
                        if (!audioConnected) {
                            audioStatus = "আগে অডিও সংযোগ সম্পন্ন হতে দিন"
                        } else {
                            scope.launch {
                                try {
                                    val nextState = !micOn
                                    audioManager.setMicrophoneEnabled(nextState)
                                    micOn = nextState
                                    audioStatus = if (nextState) "তোমার মাইক চালু আছে" else "তোমার মাইক বন্ধ"
                                } catch (error: Exception) {
                                    audioStatus = "মাইক পরিবর্তন হয়নি: ${error.message ?: "আবার চেষ্টা করুন"}"
                                }
                            }
                        }
                    },
                    onLeave = { leaveActiveRoom() }
                )
            } else {
                Scaffold(
                    containerColor = Ink,
                    floatingActionButton = {
                        ExtendedFloatingActionButton(
                            onClick = { showCreate = true },
                            containerColor = Brush.horizontalGradient(listOf(Pink, Violet)).let { Violet },
                            contentColor = Color.White,
                            icon = { Icon(Icons.Default.VideoCall, null) },
                            text = { Text("Go Live", fontWeight = FontWeight.Bold) }
                        )
                    },
                    bottomBar = {
                        NavigationBar(containerColor = Color(0xFF07152D), contentColor = Color.White) {
                            NavigationBarItem(selectedTab == 0, { selectedTab = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Home") })
                            NavigationBarItem(selectedTab == 1, { selectedTab = 1 }, icon = { Icon(Icons.Default.Explore, null) }, label = { Text("Discover") })
                            NavigationBarItem(selectedTab == 2, { selectedTab = 2 }, icon = { Icon(Icons.Default.MailOutline, null) }, label = { Text("Messages") })
                            NavigationBarItem(selectedTab == 3, { selectedTab = 3 }, icon = { Icon(Icons.Default.Person, null) }, label = { Text("Profile") })
                        }
                    }
                ) { padding ->
                    when (selectedTab) {
                        0 -> HomeScreen(rooms, Modifier.padding(padding), { activeRoom = it }, { showCreate = true }, { selectedTab = 3 })
                        1 -> DiscoverScreen(rooms, Modifier.padding(padding), { activeRoom = it })
                        2 -> MessagesScreen(Modifier.padding(padding))
                        else -> ProfileScreen(Modifier.padding(padding))
                    }
                }
                if (showCreate) CreateRoomDialog(
                    onDismiss = { showCreate = false },
                    onCreate = { name ->
                        val room = VoiceRoom(name, "তোমার নতুন লাইভ রুম", 1, "You", "New")
                        rooms.add(0, room); showCreate = false; activeRoom = room
                    }
                )
            }
            if (showExitConfirmation) {
                AlertDialog(
                    onDismissRequest = { showExitConfirmation = false },
                    containerColor = Panel,
                    title = { Text("VoxMeet থেকে বের হবেন?", color = Color.White) },
                    text = { Text("আপনি কি অ্যাপটি বন্ধ করতে চান?", color = Muted) },
                    confirmButton = {
                        TextButton(onClick = { (context as? Activity)?.finish(); showExitConfirmation = false }) {
                            Text("হ্যাঁ, বের হব", color = Pink)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showExitConfirmation = false }) {
                            Text("না, থাকব", color = Aqua)
                        }
                    }
                )
            }
        }
    }
}

@Composable
fun HomeScreen(rooms: List<VoiceRoom>, modifier: Modifier = Modifier, onJoin: (VoiceRoom) -> Unit, onGoLive: () -> Unit, onNotifications: () -> Unit) {
    var selectedFeed by remember { mutableStateOf("Popular") }
    var selectedCategory by remember { mutableStateOf("All") }
    var search by remember { mutableStateOf("") }
    val categories = listOf("All", "বাংলা", "Music", "Community", "Chill")
    val feeds = listOf("Nearby", "Popular", "Featured", "Explore")
    val visibleRooms = rooms.filter { room ->
        (selectedCategory == "All" || room.tag.equals(selectedCategory, true) ||
            room.topic.contains(selectedCategory, true)) &&
        (search.isBlank() || room.title.contains(search, true) || room.host.contains(search, true) || room.topic.contains(search, true))
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("VOXMEET", color = Aqua, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
                    Text("Live community", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                }
                IconButton(onClick = onGoLive) {
                    Icon(Icons.Default.Videocam, "Go Live", tint = Aqua, modifier = Modifier.size(25.dp))
                }
                IconButton(onClick = onNotifications) {
                    Icon(Icons.Default.NotificationsNone, "Notifications", tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xFF102A50), Color(0xFF08172F))))
                .border(1.dp, Color(0xFF3D8DEB).copy(alpha = .45f), RoundedCornerShape(13.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, tint = Aqua, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(9.dp))
                androidx.compose.foundation.text.BasicTextField(
                    value = search, onValueChange = { search = it }, modifier = Modifier.weight(1f),
                    singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 13.sp),
                    cursorBrush = Brush.verticalGradient(listOf(Aqua, Violet)),
                    decorationBox = { inner -> Box { if (search.isEmpty()) Text("রুম, হোস্ট বা বিষয় খুঁজুন", color = Muted, fontSize = 13.sp); inner() } }
                )
                if (search.isNotEmpty()) IconButton(onClick = { search = "" }, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Default.Close, null, tint = Muted, modifier = Modifier.size(16.dp))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                feeds.forEach { feed ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { selectedFeed = feed }) {
                        Text(feed, color = if (selectedFeed == feed) Color.White else Muted, fontSize = 14.sp,
                            fontWeight = if (selectedFeed == feed) FontWeight.Bold else FontWeight.Normal)
                        Spacer(Modifier.height(5.dp))
                        Box(Modifier.width(if (selectedFeed == feed) 23.dp else 6.dp).height(3.dp)
                            .clip(CircleShape).background(if (selectedFeed == feed) Aqua else Color.Transparent))
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { category ->
                    val active = selectedCategory == category
                    Text(category, color = if (active) Color.White else Muted, fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clip(RoundedCornerShape(20.dp))
                            .background(if (active) Color(0xFF9A742C) else Panel2)
                            .clickable { selectedCategory = category }
                            .padding(horizontal = 13.dp, vertical = 8.dp))
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("LIVE ROOMS", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                Spacer(Modifier.weight(1f))
                Text("${visibleRooms.size} live", color = Muted, fontSize = 10.sp)
            }
        }
        if (visibleRooms.isEmpty()) {
            item { Text("এখন কোনো লাইভ রুম পাওয়া যায়নি।", color = Muted, modifier = Modifier.padding(vertical = 24.dp)) }
        } else {
            items(visibleRooms.chunked(2)) { rowRooms ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowRooms.forEach { room -> LiveRoomTile(room, Modifier.weight(1f)) { onJoin(room) } }
                    if (rowRooms.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                .background(Brush.horizontalGradient(listOf(Color(0xFF9A742C), Color(0xFF0D2850))))
                .clickable { onGoLive() }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("তোমার নিজের লাইভ শুরু করো", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("বন্ধুদের সঙ্গে কথা বলো ও কমিউনিটি তৈরি করো", color = Color(0xFFB8DFFF), fontSize = 10.sp)
                }
                Icon(Icons.Default.Videocam, null, tint = Color.White, modifier = Modifier.size(28.dp))
            }
        }
    }
}

@Composable
fun LiveRoomTile(room: VoiceRoom, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Panel).clickable { onClick() }) {
        Box(Modifier.fillMaxWidth().height(174.dp)
            .background(Brush.linearGradient(listOf(Color(0xFF9A742C), Color(0xFF17191F), Color(0xFF7FC2FF))))) {
            Icon(Icons.Default.Groups, null, tint = Color.White.copy(alpha = .20f),
                modifier = Modifier.align(Alignment.Center).size(76.dp))
            Box(Modifier.fillMaxWidth().height(70.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .78f)))))
            Row(Modifier.align(Alignment.TopStart).padding(7.dp).clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF3D8DEB)).padding(horizontal = 7.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White))
                Spacer(Modifier.width(4.dp))
                Text("LIVE", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold)
            }
            Row(Modifier.align(Alignment.TopEnd).padding(7.dp).clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = .35f)).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.People, null, tint = Color.White, modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(3.dp))
                Text("${room.people}", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.align(Alignment.BottomStart).padding(9.dp)) {
                Text(room.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                Text(room.host, color = Color.White.copy(alpha = .82f), fontSize = 9.sp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(room.tag, color = Aqua, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
            Icon(Icons.Default.ChevronRight, null, tint = Muted, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun StoryAvatar(initial: String, name: String, live: Boolean, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(62.dp).clip(CircleShape).background(Brush.linearGradient(listOf(color, Violet))).padding(3.dp).clip(CircleShape).background(Panel), contentAlignment = Alignment.Center) {
            Text(initial, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            if (live) Text("LIVE", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.align(Alignment.BottomCenter).clip(RoundedCornerShape(8.dp)).background(Pink).padding(horizontal = 7.dp, vertical = 2.dp))
        }
        Text(name, color = Muted, fontSize = 11.sp)
    }
}

@Composable
fun LiveRoomCard(room: VoiceRoom, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF9A742C), Color(0xFF17191F), Color(0xFF7FC2FF))))) {
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .16f), Color.Transparent, Color.Black.copy(alpha = .12f)))))
                Icon(Icons.Default.Groups, null, tint = Color.White.copy(alpha = .20f), modifier = Modifier.align(Alignment.Center).size(88.dp))
                Text("● LIVE NOW", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(Pink).padding(horizontal = 9.dp, vertical = 6.dp))
                Row(Modifier.align(Alignment.TopEnd).padding(9.dp).clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = .30f)).padding(horizontal = 9.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.People, null, tint = Color.White, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${room.people}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
                Text(room.tag.uppercase(), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(7.dp))
                        .background(Color.Black.copy(alpha = .28f)).padding(horizontal = 8.dp, vertical = 5.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Pink, Violet))), contentAlignment = Alignment.Center) {
                    Text(room.host.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(room.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text("Host: ${room.host}", color = Muted, fontSize = 10.sp)
                }
                Icon(Icons.Default.FavoriteBorder, null, tint = Pink)
            }
            Text(room.topic, color = Muted, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(room.tag, color = Aqua, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(7.dp)).background(Aqua.copy(alpha = .10f)).padding(horizontal = 8.dp, vertical = 5.dp))
                Text("রুমে যোগ দিন  ›", color = Pink, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
fun RoomScreen(room: VoiceRoom, micOn: Boolean, audioConnected: Boolean, audioStatus: String, participants: List<RoomParticipant>, messages: List<String>, onSendChat: (String) -> Unit, onMic: () -> Unit, onLeave: () -> Unit) {
    var notice by remember { mutableStateOf("LiveKit-এর সদস্য তালিকা") }
    var showPk by remember { mutableStateOf(false) }
    var showChat by remember { mutableStateOf(false) }
    var chatText by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF17191F), Ink))).padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("←  Back", color = Color.White, modifier = Modifier.clickable { onLeave() })
            Text("● LIVE ROOM", color = Pink, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text("👥 ${participants.size}", color = Color.White, fontSize = 12.sp)
        }
        Spacer(Modifier.height(18.dp))
        Text(room.title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold)
        Text("Host: ${room.host}  •  ${room.topic}", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("VOICE SEATS", color = Aqua, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.5.sp)
            Text("${participants.size}/12 সদস্য", color = Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(4) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(3) { col ->
                        val index = row * 3 + col
                        val occupant = participants.getOrNull(index)
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(15.dp))
                                .background(if (occupant == null) Panel.copy(alpha = .75f) else Panel2)
                                .clickable {
                                    notice = when { occupant == null -> "এই সিটটি খালি"; occupant.isLocal -> "এটি আপনার সিট"; else -> "সদস্য: ${occupant.name}" }
                                }.padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                Modifier.size(48.dp).clip(CircleShape)
                                    .background(if (occupant == null) Color(0xFF102A50) else if (occupant.isLocal) Violet else Color(0xFF285B91)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (occupant == null) {
                                    Icon(Icons.Default.Add, null, tint = Aqua, modifier = Modifier.size(24.dp))
                                } else {
                                    Text(occupant.name.take(1).uppercase(), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Text(occupant?.name ?: "খালি সিট", color = if (occupant == null) Muted else Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(when { occupant == null -> "TAP TO JOIN"; occupant.isLocal -> "YOU"; else -> "GUEST" }, color = if (occupant?.isLocal == true) Aqua else Muted, fontSize = 8.sp)
                        }
                    }
                }
            }
        }
        Text(notice, color = Aqua, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        Text(audioStatus, color = if (audioConnected) Aqua else Color(0xFF68B5FF), fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = .18f)).padding(10.dp)) {
            Text("LIVE CHAT", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(messages.takeLast(2).joinToString("\\n").ifBlank { "এখনো কোনো মেসেজ নেই" }, color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledIconButton(onClick = onMic, modifier = Modifier.size(52.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (micOn) Aqua else Violet)) {
                Icon(if (micOn) Icons.Default.Mic else Icons.Default.MicOff, null, tint = Ink)
            }
            FilledTonalIconButton(onClick = { showChat = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Chat, "Chat")
            }
            FilledTonalIconButton(onClick = { showPk = true }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Bolt, "PK")
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onLeave, colors = ButtonDefaults.buttonColors(containerColor = Pink)) { Text("Leave") }
        }
        Text(if (micOn) "মাইক চালু আছে" else "মাইক বন্ধ আছে", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
        Text("রিয়েল-টাইম অডিও ও চ্যাট: LiveKit", color = Aqua, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
    }

    if (showPk) {
        AlertDialog(
            onDismissRequest = { showPk = false }, containerColor = Panel,
            title = { Text("PK Challenge", color = Color.White) },
            text = { Text("অন্য একটি রুমের সঙ্গে ভয়েস PK চ্যালেঞ্জ শুরু করার ঘোষণা পাঠাও। প্রতিপক্ষ নির্বাচন, লাইভ স্কোর ও সময় গণনার জন্য সার্ভার-সাইড PK সেশন প্রয়োজন।", color = Muted) },
            confirmButton = { TextButton(onClick = { onSendChat("⚔️ PK Challenge শুরু করার আহ্বান!"); showPk = false; notice = "PK challenge invitation পাঠানো হয়েছে" }) { Text("চ্যালেঞ্জ পাঠাও") } },
            dismissButton = { TextButton(onClick = { showPk = false }) { Text("বন্ধ") } }
        )
    }
    if (showChat) {
        AlertDialog(
            onDismissRequest = { showChat = false },
            containerColor = Panel,
            title = { Text("Live Chat", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(messages.takeLast(8).joinToString("\\n").ifBlank { "এখনো কোনো মেসেজ নেই" }, color = Muted, fontSize = 12.sp)
                    OutlinedTextField(value = chatText, onValueChange = { chatText = it }, label = { Text("মেসেজ লিখুন") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val outgoing = chatText.trim()
                    if (outgoing.isNotEmpty()) onSendChat(outgoing)
                    chatText = ""
                }) { Text("পাঠান") }
            },
            dismissButton = { TextButton(onClick = { showChat = false }) { Text("বন্ধ") } }
        )
    }
}

@Composable
fun Avatar(initial: String, name: String, speaking: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(66.dp).background(if (speaking) Violet else Panel2, CircleShape), contentAlignment = Alignment.Center) {
            Text(initial, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(7.dp))
        Text(name, color = Color.White, fontSize = 12.sp)
        if (speaking) Text("Host", color = Aqua, fontSize = 10.sp)
    }
}

@Composable
fun CreateRoomDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = { Text("নতুন Live Room", color = Color.White) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("রুমের নাম") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (name.isNotBlank()) onCreate(name.trim()) }) { Text("তৈরি করো") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("বাতিল") } }
    )
}

@Composable
fun PlaceholderScreen(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.AutoAwesome, null, tint = Pink, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
        Text("এই অংশটি পরবর্তী ধাপে তৈরি হবে", color = Violet, fontSize = 12.sp)
    }
}


data class SocialPost(
    val id: String, val uid: String, val name: String, val caption: String,
    val mediaUrl: String, val mediaType: String, val createdAt: Long
)

@Composable
fun DiscoverScreen(rooms: List<VoiceRoom>, modifier: Modifier = Modifier, onJoin: (VoiceRoom) -> Unit) {
    val context = LocalContext.current
    val auth = remember { FirebaseAuth.getInstance() }
    val root = remember { com.google.firebase.database.FirebaseDatabase.getInstance(VoxMeetDatabase.DATABASE_URL).reference }
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("সব") }
    var caption by remember { mutableStateOf("") }
    var posts by remember { mutableStateOf<List<SocialPost>>(emptyList()) }
    var loadingPosts by remember { mutableStateOf(true) }
    var postError by remember { mutableStateOf("") }
    val filters = listOf("সব", "বাংলা", "Music", "Community", "Chill")
    val filtered = rooms.filter { room ->
        (query.isBlank() || room.title.contains(query, true) || room.topic.contains(query, true) || room.host.contains(query, true)) &&
            (category == "সব" || room.tag.equals(category, true) || room.topic.contains(category, true))
    }

    LaunchedEffect(Unit) {
        try {
            val snapshot = root.child("socialPosts").get().await()
            posts = snapshot.children.mapNotNull { child ->
                val uid = child.child("uid").getValue(String::class.java) ?: return@mapNotNull null
                val url = child.child("mediaUrl").getValue(String::class.java) ?: return@mapNotNull null
                SocialPost(child.key ?: return@mapNotNull null, uid,
                    child.child("name").getValue(String::class.java) ?: "VoxMeet User",
                    child.child("caption").getValue(String::class.java).orEmpty(), url,
                    child.child("mediaType").getValue(String::class.java) ?: "image",
                    child.child("createdAt").getValue(Long::class.java) ?: 0L)
            }.sortedByDescending { it.createdAt }
        } catch (error: Exception) {
            postError = "পোস্ট লোড হয়নি: " + (error.localizedMessage ?: "Database Rules পরীক্ষা করুন")
        } finally { loadingPosts = false }
    }

    LazyColumn(modifier = modifier.fillMaxSize().background(Color(0xFF061126)),
        contentPadding = PaddingValues(16.dp, 14.dp, 16.dp, 100.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("DISCOVER", color = Pink, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
            Text("নতুন মানুষ, নতুন গল্প", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            Text("রিলস, ছবি, ভিডিও এবং লাইভ কমিউনিটি", color = Muted, fontSize = 12.sp)
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("কিছু শেয়ার করুন", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                OutlinedTextField(value = caption, onValueChange = { caption = it.take(500) },
                    modifier = Modifier.fillMaxWidth(), minLines = 2,
                    placeholder = { Text("আপনার ছবি বা ভিডিওর সঙ্গে কিছু লিখুন...", color = Muted) },
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = Violet, unfocusedBorderColor = Panel2, cursorColor = Pink,
                        focusedContainerColor = Ink, unfocusedContainerColor = Ink))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { postError = "ছবি পোস্ট আপাতত বন্ধ: Firebase Spark Free-তে Cloud Storage ব্যবহার করা যায় না।" }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PhotoLibrary, null, tint = Aqua); Spacer(Modifier.width(5.dp)); Text("ছবি পোস্ট")
                    }
                    OutlinedButton(onClick = { postError = "ভিডিও পোস্ট আপাতত বন্ধ: Firebase Spark Free-তে Cloud Storage ব্যবহার করা যায় না।" }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.VideoLibrary, null, tint = Pink); Spacer(Modifier.width(5.dp)); Text("ভিডিও / রিলস")
                    }
                }
                if (postError.isNotBlank()) Text(postError, color = Pink, fontSize = 11.sp)
                Text("Spark Free প্ল্যানে ছবি/ভিডিও আপলোড বন্ধ রাখা হয়েছে। Avatar ব্যবহার করা যাবে।", color = Muted, fontSize = 10.sp)
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF102A50), Color(0xFF08172F))))
                    .border(1.dp, Color(0xFF3D8DEB).copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, contentDescription = "Search", tint = Aqua, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                androidx.compose.foundation.text.BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = Brush.verticalGradient(listOf(Aqua, Color(0xFFE0B85C))),
                    decorationBox = { innerTextField ->
                        Box {
                            if (query.isEmpty()) {
                                Text("রুম বা বিষয় খুঁজুন", color = Color(0xFFB8B1A1), fontSize = 13.sp)
                            }
                            innerTextField()
                        }
                    }
                )
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search", tint = Muted, modifier = Modifier.size(17.dp))
                    }
                } else {
                    Box(
                        Modifier.size(25.dp).clip(CircleShape)
                            .background(Color(0xFF3D8DEB).copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "Search filters", tint = Color(0xFFF2D98B), modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEach { filter ->
                    val selected = category == filter
                    Text(filter, color = if (selected) Color.White else Muted, fontSize = 12.sp,
                        modifier = Modifier.clip(RoundedCornerShape(22.dp)).background(if (selected) Violet else Panel)
                            .clickable { category = filter }.padding(horizontal = 15.dp, vertical = 9.dp))
                }
            }
        }
        item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DiscoverStat("LIVE ROOMS", rooms.size.toString(), "●", Pink, Modifier.weight(1f))
            DiscoverStat("POSTS", posts.size.toString(), "✦", Aqua, Modifier.weight(1f))
        } }
        item { Text("ছবি ও রিলস", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
        if (loadingPosts) item { CircularProgressIndicator(color = Aqua, modifier = Modifier.size(24.dp)) }
        else if (posts.isEmpty()) item { Text("এখনো কোনো পোস্ট নেই। প্রথম ছবি বা ভিডিওটি আপনিই শেয়ার করুন!", color = Muted, fontSize = 12.sp) }
        else items(posts, key = { it.id }) { post ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Violet, Pink))),
                        contentAlignment = Alignment.Center) { Text(post.name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(post.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(if (post.mediaType == "video") "ভিডিও / রিলস" else "ছবি পোস্ট", color = Aqua, fontSize = 10.sp)
                    }
                }
                if (post.caption.isNotBlank()) Text(post.caption, color = Color.White, fontSize = 13.sp)
                if (post.mediaType == "image") AsyncImage(model = post.mediaUrl, contentDescription = "Community photo post",
                    modifier = Modifier.fillMaxWidth().heightIn(min = 170.dp, max = 360.dp).clip(RoundedCornerShape(12.dp)))
                else Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel2).clickable {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(post.mediaUrl), "video/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    } catch (error: Exception) { postError = "ভিডিও চালানো যায়নি: " + error.localizedMessage }
                }.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.PlayCircle, null, tint = Pink, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.width(9.dp)); Text("ভিডিও / রিলস চালাতে চাপ দিন", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            Text("LIVE ROOMS", color = Pink, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            Text("লাইভ আড্ডায় যোগ দিন", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
        if (filtered.isEmpty()) item { Text("কোনো রুম পাওয়া যায়নি। অন্য নামে খুঁজে দেখুন।", color = Muted, modifier = Modifier.padding(18.dp)) }
        else items(filtered) { room -> LiveRoomCard(room) { onJoin(room) } }
    }
}

@Composable
fun DiscoverStat(label: String, value: String, symbol: String, tint: Color, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(15.dp)).background(Panel).padding(14.dp)) {
        Text(symbol, color = tint, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(value, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
fun MessagesScreen(modifier: Modifier = Modifier) {
    val auth = remember { FirebaseAuth.getInstance() }
    val database = remember { VoxMeetDatabase(auth) }
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var messageDraft by remember { mutableStateOf("") }
    var chats by remember { mutableStateOf<List<VoxMeetChatSummary>>(emptyList()) }
    var selectedChat by remember { mutableStateOf<VoxMeetChatSummary?>(null) }
    var messages by remember { mutableStateOf<List<VoxMeetMessage>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    suspend fun refreshChats() {
        chats = database.getMyChats()
    }
    LaunchedEffect(auth.currentUser?.uid) {
        loading = true
        try {
            refreshChats()
            status = if (chats.isEmpty()) "৮ সংখ্যার VoxMeet ID দিয়ে নতুন কথোপকথন শুরু করুন।" else ""
        } catch (error: Exception) {
            status = error.message ?: "ইনবক্স লোড হয়নি।"
        } finally {
            loading = false
        }
    }
    LaunchedEffect(selectedChat?.chatId) {
        val chat = selectedChat ?: return@LaunchedEffect
        try {
            database.observeMessages(chat.chatId).collect { incoming ->
                messages = incoming
            }
        } catch (error: Exception) {
            status = error.message ?: "মেসেজ লোড হয়নি।"
        }
    }

    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("VOXMEET PRIVATE CHAT", color = Pink, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                Text(if (selectedChat == null) "Messages" else selectedChat?.peerName.orEmpty(),
                    color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            }
            if (selectedChat != null) {
                TextButton(onClick = { selectedChat = null; messages = emptyList(); status = "" }) {
                    Text("ইনবক্স", color = Aqua)
                }
            } else {
                IconButton(onClick = {
                    scope.launch {
                        loading = true
                        try { refreshChats(); status = "" }
                        catch (error: Exception) { status = error.message ?: "রিফ্রেশ হয়নি" }
                        finally { loading = false }
                    }
                }) { Icon(Icons.Default.Refresh, "Refresh", tint = Aqua) }
            }
        }
        if (selectedChat == null) {
            Text("বন্ধুদের সঙ্গে ব্যক্তিগতভাবে কথা বলুন", color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.filter(Char::isDigit).take(8) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("VoxMeet ID") },
                    placeholder = { Text("৮ সংখ্যার ID") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = Violet, unfocusedBorderColor = Panel2,
                        cursorColor = Pink, focusedContainerColor = Panel, unfocusedContainerColor = Panel
                    )
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = query.length == 8 && !loading,
                    onClick = {
                        scope.launch {
                            loading = true
                            status = ""
                            try {
                                val peer = database.findProfileByNumericId(query)
                                if (peer == null) status = "এই ID-তে কোনো ব্যবহারকারী পাওয়া যায়নি।"
                                else {
                                    val chatId = database.openConversation(peer)
                                    val summary = VoxMeetChatSummary(chatId, peer.uid, peer.name, "", System.currentTimeMillis())
                                    selectedChat = summary
                                    refreshChats()
                                }
                            } catch (error: Exception) {
                                status = error.message ?: "চ্যাট শুরু করা যায়নি।"
                            } finally { loading = false }
                        }
                    }
                ) { Icon(Icons.Default.Search, "Find") }
            }
            Spacer(Modifier.height(14.dp))
            Text("RECENT CHATS", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            Spacer(Modifier.height(8.dp))
            if (loading) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Aqua)
                }
            } else if (chats.isEmpty()) {
                Text("এখনো কোনো ব্যক্তিগত চ্যাট নেই। উপরের ID দিয়ে কাউকে খুঁজুন।", color = Muted, fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 18.dp))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(chats, key = { it.chatId }) { chat ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                                .background(Brush.horizontalGradient(listOf(Panel, Color(0xFF0B1F3D))))
                                .clickable {
                                    selectedChat = chat
                                    status = ""
                                }.padding(13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(46.dp).clip(CircleShape)
                                .background(Brush.linearGradient(listOf(Violet, Pink))), contentAlignment = Alignment.Center) {
                                Text(chat.peerName.take(1).uppercase(), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text(chat.peerName.ifBlank { "VoxMeet User" }, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text(chat.lastMessage.ifBlank { "কথোপকথন শুরু করুন" }, color = Muted, fontSize = 11.sp, maxLines = 1)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = Aqua)
                        }
                    }
                }
            }
        } else {
            Text("ব্যক্তিগত কথোপকথন • শুধু অংশগ্রহণকারীরা দেখতে পারবেন", color = Muted, fontSize = 10.sp)
            Spacer(Modifier.height(8.dp))
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF091B35)).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(messages, key = { it.id }) { item ->
                    val mine = item.senderUid == auth.currentUser?.uid
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Column(
                            Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(14.dp))
                                .background(if (mine) Color(0xFF9A742C) else Panel2).padding(horizontal = 12.dp, vertical = 9.dp)
                        ) {
                            Text(item.text, color = Color.White, fontSize = 13.sp)
                            Text(if (mine) "You" else selectedChat?.peerName.orEmpty(),
                                color = Color.White.copy(alpha = .65f), fontSize = 9.sp)
                        }
                    }
                }
                if (messages.isEmpty()) item {
                    Text("এখানে প্রথম মেসেজটি পাঠান।", color = Muted, fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth().padding(18.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = messageDraft, onValueChange = { if (it.length <= 2000) messageDraft = it },
                    modifier = Modifier.weight(1f), placeholder = { Text("মেসেজ লিখুন...") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = Violet, unfocusedBorderColor = Panel2,
                        cursorColor = Pink, focusedContainerColor = Panel, unfocusedContainerColor = Panel
                    )
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    enabled = messageDraft.isNotBlank() && !sending,
                    onClick = {
                        val chat = selectedChat ?: return@IconButton
                        val outgoing = messageDraft.trim()
                        scope.launch {
                            sending = true
                            try {
                                database.sendMessage(chat, outgoing)
                                messageDraft = ""
                                messages = database.getMessages(chat.chatId)
                                refreshChats()
                                status = ""
                            } catch (error: Exception) {
                                status = error.message ?: "মেসেজ পাঠানো যায়নি।"
                            } finally { sending = false }
                        }
                    }
                ) { Icon(Icons.Default.Send, "Send", tint = if (messageDraft.isNotBlank()) Aqua else Muted) }
            }
        }
        if (status.isNotBlank()) Text(status, color = Pink, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun ProfileScreen(modifier: Modifier = Modifier) {
    val auth = remember { FirebaseAuth.getInstance() }
    val accountUser = auth.currentUser
    val database = remember { VoxMeetDatabase(auth) }
    val scope = rememberCoroutineScope()

    var profile by remember { mutableStateOf<VoxMeetProfile?>(null) }
    var profileLoading by remember { mutableStateOf(true) }
    var profileError by remember { mutableStateOf("") }
    var followerCount by remember { mutableIntStateOf(0) }
    var followingCount by remember { mutableIntStateOf(0) }

    var showSignOutConfirmation by remember { mutableStateOf(false) }
    var showAvatarPicker by remember { mutableStateOf(false) }
    var showEdit by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var showCreatorStudio by remember { mutableStateOf(false) }
    var showEvents by remember { mutableStateOf(false) }
    var showMyPosts by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showNotifications by remember { mutableStateOf(false) }
    var notifications by remember { mutableStateOf<List<Map<String, Any?>>>(emptyList()) }

    var draftName by remember { mutableStateOf("") }
    var draftBio by remember { mutableStateOf("") }
    var draftGender by remember { mutableStateOf("Male") }
    var profileName by remember { mutableStateOf("VoxMeet User") }
    var profileBio by remember { mutableStateOf("নতুন কমিউনিটি সদস্য") }

    var searchId by remember { mutableStateOf("") }
    var foundProfile by remember { mutableStateOf<VoxMeetProfile?>(null) }
    var searchMessage by remember { mutableStateOf("") }
    var isFollowingFound by remember { mutableStateOf(false) }
    var searchBusy by remember { mutableStateOf(false) }
    var actionBusy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                actionBusy = true
                profileError = ""
                try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    database.updatePhotoUrl(uri.toString())
                    profile = profile?.copy(photoUrl = uri.toString())
                    showAvatarPicker = false
                } catch (error: Exception) {
                    profileError = error.message ?: "ছবি নির্বাচন বা সংরক্ষণ করা যায়নি"
                } finally { actionBusy = false }
            }
        }
    }

    var privateProfile by remember { mutableStateOf(false) }
    var allowMessages by remember { mutableStateOf(true) }
    var showOnlineStatus by remember { mutableStateOf(true) }
    var notificationsEnabled by remember { mutableStateOf(true) }
    var soundEnabled by remember { mutableStateOf(true) }
    var vibrationEnabled by remember { mutableStateOf(true) }

    suspend fun refreshProfile() {
        val loaded = database.getMyProfile()
            ?: database.createOrLoadProfile(
                name = accountUser?.displayName ?: accountUser?.email?.substringBefore("@") ?: "VoxMeet User"
            )
        profile = loaded
        profileName = loaded.name.ifBlank { "VoxMeet User" }
        profileBio = loaded.bio
        followerCount = database.getFollowerCount(loaded.uid)
        followingCount = database.getFollowingCount(loaded.uid)
    }

    LaunchedEffect(accountUser?.uid) {
        if (accountUser != null) {
            profileLoading = true
            profileError = ""
            try {
                refreshProfile()
            } catch (error: Exception) {
                profileError = error.message ?: "Firebase profile load failed."
            } finally {
                profileLoading = false
            }
        } else {
            profileLoading = false
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp, 14.dp, 16.dp, 100.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("VOXMEET", color = Color(0xFFE0B85C), fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 3.sp)
                    Text("আমার প্রোফাইল", color = Color(0xFFB8DFFF), fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
                }
                IconButton(onClick = {
                    scope.launch {
                        try {
                            notifications = database.getFollowNotifications()
                            showNotifications = true
                        } catch (error: Exception) {
                            profileError = error.message ?: "নোটিফিকেশন লোড হয়নি"
                        }
                    }
                }) { Icon(Icons.Default.NotificationsNone, "Notifications", tint = Color.White) }
                IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Settings", tint = Color.White) }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF0A1C38), Color(0xFF17191F), Color(0xFF0D2850))))
                .padding(horizontal = 16.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    IconButton(onClick = { showSettings = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Settings, "Settings", tint = Color(0xFF9DD2FF), modifier = Modifier.size(21.dp))
                    }
                }
                Box(Modifier.size(112.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF1769D2), Color(0xFFE0B85C))))
                    .clickable { showAvatarPicker = true },
                    contentAlignment = Alignment.Center) {
                    val photo = profile?.photoUrl?.takeIf { it.isNotBlank() } ?: accountUser?.photoUrl?.toString().orEmpty()
                    if (photo.startsWith("https://") || photo.startsWith("http://") || photo.startsWith("content://")) {
                        AsyncImage(model = photo, contentDescription = "Profile photo", modifier = Modifier.fillMaxSize().clip(CircleShape))
                    } else {
                        Text(if (photo.startsWith("avatar:")) photo.removePrefix("avatar:") else profileName.take(1).uppercase(),
                            color = Color.White, fontSize = 42.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(profileName, color = Color(0xFFB8DFFF), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Text("VoxMeet ID: ${profile?.numericId ?: if (profileLoading) "লোড হচ্ছে..." else "তৈরি হয়নি"}",
                    color = Color(0xFFB8B1A1), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ProfileMetric("0", "Friends")
                    ProfileMetric(followingCount.toString(), "Following")
                    ProfileMetric(followerCount.toString(), "Fans")
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    ProfileQuickTile("✦", "Creator", Color(0xFF102D55), Color(0xFFE0B85C), Modifier.weight(1f)) { showCreatorStudio = true }
                    ProfileQuickTile("◈", "Events", Color(0xFF102D55), Color(0xFFF2D98B), Modifier.weight(1f)) { showEvents = true }
                    ProfileQuickTile("▣", "My Posts", Color(0xFF102D55), Color(0xFFE0B85C), Modifier.weight(1f)) { showMyPosts = true }
                }
                if (profileLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color(0xFFE0B85C), strokeWidth = 2.dp)
            }
        }
        if (profileError.isNotBlank()) {
            item { Text(profileError, color = Pink, fontSize = 11.sp) }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Panel).padding(14.dp)) {
                Text("Find people by VoxMeet ID", color = Color.White, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchId, onValueChange = { searchId = it.filter(Char::isDigit).take(8) },
                        modifier = Modifier.weight(1f), singleLine = true,
                        placeholder = { Text("৮ সংখ্যার User ID") },
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            focusedBorderColor = Violet, unfocusedBorderColor = Panel2, cursorColor = Pink)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = {
                        scope.launch {
                            searchBusy = true
                            foundProfile = null
                            searchMessage = ""
                            try {
                                val found = database.findProfileByNumericId(searchId)
                                foundProfile = found
                                if (found == null) searchMessage = "এই ID-তে কোনো ব্যবহারকারী পাওয়া যায়নি।"
                                else isFollowingFound = database.isFollowing(found.uid)
                            } catch (error: Exception) {
                                searchMessage = error.message ?: "সার্চ করা যায়নি"
                            } finally { searchBusy = false }
                        }
                    }, enabled = !searchBusy && searchId.length == 8) {
                        if (searchBusy) CircularProgressIndicator(modifier = Modifier.size(17.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Default.Search, "Search")
                    }
                }
                if (searchMessage.isNotBlank()) Text(searchMessage, color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
                foundProfile?.let { target ->
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(target.name, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("ID: ${target.numericId}", color = Aqua, fontSize = 10.sp)
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    actionBusy = true
                                    try {
                                        if (isFollowingFound) database.unfollow(target.uid) else database.follow(target)
                                        isFollowingFound = !isFollowingFound
                                        refreshProfile()
                                    } catch (error: Exception) {
                                        searchMessage = error.message ?: "Follow action failed"
                                    } finally { actionBusy = false }
                                }
                            },
                            enabled = !actionBusy
                        ) {
                            Text(if (actionBusy) "..." else if (isFollowingFound) "Following" else "Follow")
                        }
                    }
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Panel).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.VerifiedUser, null, tint = Aqua, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("SIGNED IN", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text(accountUser?.email ?: accountUser?.phoneNumber ?: "VoxMeet account", color = Color.White, fontSize = 12.sp)
                }
            }
        }
        item { Text("ACCOUNT & SUPPORT", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp) }
        item { ProfileMenuRow("✎", "Edit Profile", "নাম, লিঙ্গ ও পরিচিতি") {
            draftName = profileName
            draftBio = profileBio
            draftGender = profile?.gender?.ifBlank { "Male" } ?: "Male"
            showEdit = true
        } }
        item { ProfileMenuRow("♧", "Privacy & Safety", "অ্যাকাউন্ট সুরক্ষা") { showPrivacy = true } }
        item { ProfileMenuRow("♧", "Help & Support", "সাহায্য, FAQ ও যোগাযোগ") { showHelp = true } }
        item { ProfileMenuRow("⚙", "Settings", "নোটিফিকেশন ও অ্যাপের পছন্দ") { showSettings = true } }
        item { ProfileMenuRow("⇥", "Sign out", "এই ডিভাইস থেকে অ্যাকাউন্ট লগআউট") { showSignOutConfirmation = true } }
        item { Text("VoxMeet • Version 1.0 • Connect, share and shine", color = Color.Gray, fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) }
    }


    if (showAvatarPicker) {
        val avatars = listOf("👨🏻", "👩🏻", "🧑🏽", "👨🏿", "👩🏽", "🧑🏻‍💻", "👨🏻‍🎤", "👩🏻‍🎤",
            "🎧", "🧑🏻‍🚀", "👩🏿‍🦱", "👨🏽‍🦱", "😎", "🦁", "🐼", "🦊", "🌟", "🔥", "🌸", "💜")
        AlertDialog(onDismissRequest = { if (!actionBusy) showAvatarPicker = false }, containerColor = Panel,
            title = { Text("আপনার প্রোফাইল ছবি", color = Color(0xFFF2D98B), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("ফোনের গ্যালারি থেকে নিজের ছবি নিন অথবা একটি Avatar বেছে নিন।", color = Muted, fontSize = 12.sp)
                    Button(onClick = { photoPicker.launch(arrayOf("image/*")) }, enabled = !actionBusy,
                        modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9A742C))) {
                        Icon(Icons.Default.PhotoLibrary, null, tint = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text(if (actionBusy) "সংরক্ষণ হচ্ছে..." else "ফোন থেকে ছবি নির্বাচন", color = Color.White)
                    }
                    Text("প্রিমিয়াম Avatar", color = Color(0xFFF2D98B), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    avatars.chunked(4).forEachIndexed { rowIndex, line ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            line.forEachIndexed { index, avatar ->
                                val selectedAvatar = profile?.photoUrl == "avatar:$avatar"
                                Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(15.dp))
                                    .background(Brush.linearGradient(listOf(
                                        listOf(Color(0xFF1769D2), Color(0xFF0D2850), Color(0xFF174477), Color(0xFF0A1C38))[((rowIndex * 4 + index) % 4)],
                                        Color(0xFF17191F))))
                                    .border(if (selectedAvatar) 2.dp else 1.dp,
                                        if (selectedAvatar) Color(0xFFF2D98B) else Color(0xFF285B91), RoundedCornerShape(15.dp))
                                    .clickable(enabled = !actionBusy) {
                                        scope.launch {
                                            actionBusy = true
                                            profileError = ""
                                            try {
                                                database.updatePhotoUrl("avatar:$avatar")
                                                profile = profile?.copy(photoUrl = "avatar:$avatar")
                                                showAvatarPicker = false
                                            } catch (error: Exception) { profileError = error.message ?: "Avatar সংরক্ষণ হয়নি" }
                                            finally { actionBusy = false }
                                        }
                                    }, contentAlignment = Alignment.Center) {
                                    Text(avatar, fontSize = 28.sp)
                                }
                            }
                            repeat(4 - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAvatarPicker = false }, enabled = !actionBusy) { Text("বন্ধ", color = Color(0xFFF2D98B)) } }
        )
    }

    if (showSignOutConfirmation) {
        AlertDialog(onDismissRequest = { showSignOutConfirmation = false }, containerColor = Panel,
            title = { Text("Sign out?", color = Color.White) },
            text = { Text("আপনি কি VoxMeet অ্যাকাউন্ট থেকে বের হতে চান?", color = Muted) },
            confirmButton = { TextButton(onClick = { auth.signOut(); showSignOutConfirmation = false }) { Text("লগআউট", color = Pink) } },
            dismissButton = { TextButton(onClick = { showSignOutConfirmation = false }) { Text("থাক", color = Muted) } }
        )
    }
    if (showEdit) {
        AlertDialog(onDismissRequest = { showEdit = false }, containerColor = Panel,
            title = { Text("Edit Profile", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    OutlinedTextField(value = draftName, onValueChange = { draftName = it }, label = { Text("নাম") }, singleLine = true)
                    Text("Gender", color = Muted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = draftGender == "Male", onClick = { draftGender = "Male" }, label = { Text("Male") })
                        FilterChip(selected = draftGender == "Female", onClick = { draftGender = "Female" }, label = { Text("Female") })
                    }
                    OutlinedTextField(value = draftBio, onValueChange = { draftBio = it }, label = { Text("পরিচিতি / Bio") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(enabled = draftName.isNotBlank() && !actionBusy, onClick = {
                    scope.launch {
                        actionBusy = true
                        profileError = ""
                        try {
                            val saved = database.createOrLoadProfile(draftName.trim(), draftGender, profile?.photoUrl.orEmpty(), draftBio.trim())
                            profile = saved
                            profileName = saved.name
                            profileBio = saved.bio
                            runCatching {
                                auth.currentUser?.updateProfile(
                                    UserProfileChangeRequest.Builder().setDisplayName(saved.name).build()
                                )?.await()
                            }
                            showEdit = false
                        } catch (error: Exception) {
                            profileError = error.message ?: "প্রোফাইল সংরক্ষণ হয়নি"
                        } finally { actionBusy = false }
                    }
                }) { Text(if (actionBusy) "সংরক্ষণ হচ্ছে..." else "সংরক্ষণ") }
            },
            dismissButton = { TextButton(onClick = { showEdit = false }) { Text("বাতিল") } }
        )
    }
    if (showNotifications) {
        AlertDialog(onDismissRequest = { showNotifications = false }, containerColor = Panel,
            title = { Text("Follow Notifications", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (notifications.isEmpty()) Text("এখনো কোনো নোটিফিকেশন নেই।", color = Muted)
                    notifications.take(12).forEach { item ->
                        val senderUid = item["senderUid"] as? String
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(Panel2).clickable {
                                    if (!senderUid.isNullOrBlank()) {
                                        scope.launch {
                                            try {
                                                foundProfile = database.findProfileByUid(senderUid)
                                                val target = foundProfile
                                                if (target != null) {
                                                    isFollowingFound = database.isFollowing(target.uid)
                                                    searchId = target.numericId
                                                    showNotifications = false
                                                }
                                            } catch (error: Exception) {
                                                profileError = error.message ?: "প্রোফাইল খোলা যায়নি"
                                            }
                                        }
                                    }
                                }.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Person, null, tint = Aqua)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("নতুন Follow", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Text("প্রোফাইল দেখতে চাপ দিন • ${senderUid ?: "Unknown"}", color = Muted, fontSize = 9.sp)
                            }
                            Icon(Icons.Default.ChevronRight, null, tint = Muted)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showNotifications = false }) { Text("বন্ধ") } }
        )
    }
    if (showPrivacy) {
        AlertDialog(onDismissRequest = { showPrivacy = false }, containerColor = Panel,
            title = { Text("Privacy & Safety", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("প্রাইভেট প্রোফাইল", color = Color.White); Text("প্রোফাইলের দৃশ্যমানতা সীমিত", color = Muted, fontSize = 10.sp) }
                        Switch(checked = privateProfile, onCheckedChange = { privateProfile = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("মেসেজ গ্রহণ", color = Color.White); Text("অন্যদের মেসেজ পাঠাতে অনুমতি", color = Muted, fontSize = 10.sp) }
                        Switch(checked = allowMessages, onCheckedChange = { allowMessages = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text("অনলাইন স্ট্যাটাস", color = Color.White); Text("আপনি অনলাইনে আছেন কি না", color = Muted, fontSize = 10.sp) }
                        Switch(checked = showOnlineStatus, onCheckedChange = { showOnlineStatus = it })
                    }
                    Text("প্রাইভেসি সেটিংস সার্ভারে প্রয়োগের কাজ পরবর্তী ধাপে হবে।", color = Muted, fontSize = 10.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showPrivacy = false }) { Text("ঠিক আছে") } }
        )
    }
    if (showEvents) {
        AlertDialog(onDismissRequest = { showEvents = false }, containerColor = Panel,
            title = { Text("VoxMeet Events", color = Color(0xFFF2D98B), fontWeight = FontWeight.Bold) },
            text = { Text("নতুন কমিউনিটি ইভেন্ট ও লাইভ আয়োজনের তথ্য এখানে দেখানো হবে। ইভেন্ট ফিচারটি এখনো প্রস্তুত করা হচ্ছে।", color = Color.White) },
            confirmButton = { TextButton(onClick = { showEvents = false }) { Text("বন্ধ", color = Color(0xFFF2D98B)) } }
        )
    }
    if (showMyPosts) {
        AlertDialog(onDismissRequest = { showMyPosts = false }, containerColor = Panel,
            title = { Text("My Posts", color = Color(0xFFF2D98B), fontWeight = FontWeight.Bold) },
            text = { Text("আপনার পোস্টগুলো এখানে দেখা যাবে। পোস্ট সংরক্ষণ ও ছবি/ভিডিও আপলোডের ব্যাকএন্ড এখনো যুক্ত হয়নি।", color = Color.White) },
            confirmButton = { TextButton(onClick = { showMyPosts = false }) { Text("বন্ধ", color = Color(0xFFF2D98B)) } }
        )
    }
    if (showCreatorStudio) {
        AlertDialog(onDismissRequest = { showCreatorStudio = false }, containerColor = Panel,
            title = { Text("Creator Studio", color = Color(0xFFF2D98B), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("VoxMeet Creator Space", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("এখান থেকে আপনার লাইভ কমিউনিটি তৈরি ও পরিচালনা করতে পারবেন।", color = Muted)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LiveTv, null, tint = Color(0xFFE0B85C))
                        Spacer(Modifier.width(8.dp))
                        Text("লাইভ রুম শুরু করতে নিচের Go Live বাটন ব্যবহার করুন।", color = Color.White, fontSize = 13.sp)
                    }
                    Text("Creator analytics ও audience tools পরবর্তী আপডেটে যুক্ত হবে।", color = Muted, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showCreatorStudio = false }) { Text("বন্ধ", color = Color(0xFFF2D98B)) } }
        )
    }
    if (showHelp) {
        AlertDialog(onDismissRequest = { showHelp = false }, containerColor = Panel,
            title = { Text("Help & Support", color = Color.White) },
            text = { Text("• অ্যাকাউন্টে প্রবেশ করতে Email/Phone নম্বর যাচাই করুন।\n• Live Room-এ মাইক্রোফোন ব্যবহারে Android permission দিন।", color = Color.White) },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text("বন্ধ") } }
        )
    }
    if (showSettings) {
        AlertDialog(onDismissRequest = { showSettings = false }, containerColor = Panel,
            title = { Text("Settings", color = Color.White) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("নোটিফিকেশন", color = Color.White, modifier = Modifier.weight(1f)); Switch(checked = notificationsEnabled, onCheckedChange = { notificationsEnabled = it }) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("সাউন্ড", color = Color.White, modifier = Modifier.weight(1f)); Switch(checked = soundEnabled, onCheckedChange = { soundEnabled = it }) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("ভাইব্রেশন", color = Color.White, modifier = Modifier.weight(1f)); Switch(checked = vibrationEnabled, onCheckedChange = { vibrationEnabled = it }) }
                    Text("এই পছন্দগুলো এখনো ডিভাইসের সেশনে থাকে।", color = Muted, fontSize = 10.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("ঠিক আছে") } }
        )
    }
}

@Composable
fun ProfileMetric(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Color(0xFFB8DFFF), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = Color(0xFFB8B1A1), fontSize = 12.sp)
    }
}
@Composable
fun ProfileQuickTile(symbol: String, label: String, tileColor: Color, iconColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(15.dp)).background(tileColor).clickable(onClick = onClick)
        .padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(symbol, color = iconColor, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(label, color = iconColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun ProfileMenuRow(symbol: String, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Panel)
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(symbol, color = Aqua, fontSize = 20.sp, modifier = Modifier.width(34.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(subtitle, color = Muted, fontSize = 10.sp)
        }
        Text("›", color = Muted, fontSize = 22.sp)
    }
}
