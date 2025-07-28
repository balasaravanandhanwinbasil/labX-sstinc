package com.sstinc.labx

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.firebase.auth.GoogleAuthProvider
import com.sstinc.labx.ui.theme.LabXTheme
import java.util.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirebaseApp.initializeApp(this)
        enableEdgeToEdge()

        setContent {
            LabXTheme  {
                val auth = FirebaseAuth.getInstance()
                var isLoggedIn by remember { mutableStateOf(false) }
                var accessTokenState by remember { mutableStateOf<String?>(null) }

                LaunchedEffect(Unit) {
                    val currentUser = auth.currentUser
                    if (currentUser != null) {
                        isLoggedIn = true
                        currentUser.getIdToken(true).addOnSuccessListener { result ->
                            accessTokenState = result.token
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFFE0FFFF))
                ) {
                    if (isLoggedIn) {
                        MainScreen(
                            onLogout = {
                                auth.signOut()
                                isLoggedIn = false
                                accessTokenState = null
                            }
                        )
                    } else {
                        LoginScreen(onLoginSuccess = { token ->
                            accessTokenState = token
                            isLoggedIn = true
                        })
                    }
                }
            }
        }
    }
}


@Composable
fun MainScreen(
    onLogout: () -> Unit
) {
    val auth = FirebaseAuth.getInstance()
    val db = FirebaseFirestore.getInstance()
    val uid = auth.currentUser?.uid

    var selectedTab by remember { mutableStateOf(0) }
    var showProfile by remember { mutableStateOf(false) }
    var showCreateConsultation by remember { mutableStateOf(false) }

    var user by remember { mutableStateOf<User?>(null) }
    var consultations by remember { mutableStateOf(emptyList<Consultation>()) }
    var teachers by remember { mutableStateOf(emptyList<Staff>()) }
    var isLoading by remember { mutableStateOf(true) }
    var isStaff by remember { mutableStateOf(false) }

    var consultationListener by remember { mutableStateOf<ListenerRegistration?>(null) }
    val coroutineScope = rememberCoroutineScope()

    suspend fun loadUserAndData() {
        if (uid == null) return
        isLoading = true
        try {
            val userDoc = db.collection("users").document(uid).get().await()
            userDoc?.let {
                user = User(
                    id = uid,
                    firstName = it.getString("firstName") ?: "",
                    lastName = it.getString("lastName") ?: "",
                    email = it.getString("email") ?: "",
                    className = it.getString("className") ?: "",
                    registerNumber = it.getString("registerNumber") ?: "",
                    googleId = auth.currentUser?.providerData
                        ?.firstOrNull { pd -> pd.providerId == "google.com" }
                        ?.uid ?: ""
                )
                isStaff = user?.className.equals("Staff", ignoreCase = true)
            }
            val email = user?.email ?: return
            consultations = loadConsultationsFromFirestore(db, isStaff, email)
            teachers = db.collection("users")
                .whereEqualTo("className", "Staff")
                .get()
                .await()
                .documents.mapNotNull { doc ->
                    val name = "${doc.getString("firstName")} ${doc.getString("lastName")}".trim()
                    val email = doc.getString("email") ?: return@mapNotNull null
                    Staff(name, email)
                }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(uid) {
        loadUserAndData()
    }

    LaunchedEffect(user?.email, isStaff) {
        consultationListener?.remove()
        val email = user?.email ?: return@LaunchedEffect

        consultationListener = try {
            val query = if (isStaff) {
                db.collection("consultations")
                    .whereEqualTo("teacherEmail", email)
                    .orderBy("date")
            } else {
                db.collection("consultations")
                    .whereEqualTo("student", email)
                    .orderBy("date")
            }

            query.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    error.printStackTrace()
                    return@addSnapshotListener
                }
                snapshot?.let {
                    consultations = it.documents.mapNotNull { doc -> parseConsultation(doc) }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            consultationListener?.remove()
        }
    }

    fun refreshConsultations() {
        coroutineScope.launch {
            loadUserAndData()
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Today, contentDescription = null) },
                    label = { Text("Consultations") },
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 }
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Default.CalendarToday, contentDescription = null) },
                    label = { Text("Calendar") },
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 }
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (selectedTab) {
                0 -> user?.let { currentUser ->
                    ScreenWithTopBar(
                        title = "Consultations",
                        onProfileClick = { showProfile = true },
                        onLogout = {
                            auth.signOut()
                            onLogout()
                        }
                    ) {
                        ConsultationsScreen(
                            currentUser = currentUser,
                            isStaff = isStaff,
                            consultations = consultations,
                            isRefreshing = false,
                            onRefresh = ::refreshConsultations,
                            onCreateConsultation = { showCreateConsultation = true },
                            onEditConsultation = { updatedConsultation, changeReason ->
                                val updates = mapOf(
                                    "comment" to updatedConsultation.comment,
                                    "date" to updatedConsultation.date,
                                    "status" to "pending",
                                    "reason" to changeReason
                                )
                                FirebaseFirestore.getInstance().collection("consultations")
                                    .document(updatedConsultation.id)
                                    .update(updates)
                            }
                        )
                    }
                }
                1 -> user?.let { currentUser ->
                    ConsultationsCalendarScreen(
                        currentUser = currentUser,
                        isStaff = isStaff
                    )
                }
            }

            if (showCreateConsultation && user != null) {
                CreateConsultationSheet(
                    consultationId = null,
                    onDismiss = { showCreateConsultation = false },
                    onSuccess = {
                        showCreateConsultation = false
                        refreshConsultations()
                    },
                    currentUser = user!!,
                    teacherList = teachers
                )
            }

            if (showProfile && user != null) {
                ProfileScreen(
                    uid = user!!.id,
                    onDismiss = { showProfile = false },
                    onSave = { updatedUser ->
                        user = updatedUser
                        showProfile = false
                    },
                    isStaff = isStaff
                )
            }
        }
    }
}


// --- parseConsultation.kt ---

fun parseConsultation(doc: com.google.firebase.firestore.DocumentSnapshot): Consultation? {
    return try {
        val teacherName = doc.getString("teacherName") ?: return null
        val teacherEmail = doc.getString("teacherEmail") ?: ""
        val timestamp = doc.getDate("date") ?: return null
        val comment = doc.getString("comment") ?: ""
        val student = doc.getString("student") ?: ""
        val studentUid = doc.getString("studentUid") ?: ""
        val status = doc.getString("status") ?: "pending"
        val reason = doc.getString("reason") ?: ""

        Consultation(
            id = doc.id,
            teacher = Staff(teacherName, teacherEmail),
            date = timestamp,
            comment = comment,
            student = student,
            studentUid = studentUid,
            status = status,
            reason = reason
        )
    } catch (e: Exception) {
        null
    }
}

suspend fun loadConsultationsFromFirestore(
    db: FirebaseFirestore,
    isStaff: Boolean,
    email: String
): List<Consultation> {
    val querySnapshot = if (isStaff) {
        db.collection("consultations")
            .whereEqualTo("teacherEmail", email)
            .orderBy("date")
            .get(com.google.firebase.firestore.Source.SERVER)
            .await()
    } else {
        db.collection("consultations")
            .whereEqualTo("student", email)
            .orderBy("date")
            .get(com.google.firebase.firestore.Source.SERVER)
            .await()
    }

    return querySnapshot.documents.mapNotNull { doc -> parseConsultation(doc) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenWithTopBar(
    title: String,
    onProfileClick: () -> Unit,
    onLogout: () -> Unit,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title, style = MaterialTheme.typography.headlineMedium) },
            actions = {
                IconButton(onClick = onProfileClick) {
                    Icon(Icons.Default.Person, contentDescription = "Profile")
                }
                IconButton(onClick = onLogout) {
                    Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = "Logout")
                }
            }
        )
        HorizontalDivider()
        Box(modifier = Modifier.fillMaxSize()) {
            content()
        }
    }
}

@Composable
fun ProfileScreen(
    uid: String,
    onDismiss: () -> Unit,
    onSave: (User) -> Unit,
    isStaff: Boolean
) {
    val context = LocalContext.current
    val auth = FirebaseAuth.getInstance()
    val db = FirebaseFirestore.getInstance()
    var isLoading by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
        try {
            val account = task.getResult(Exception::class.java) as GoogleSignInAccount
            val credential = GoogleAuthProvider.getCredential(account.idToken, null)
            isLoading = true

            auth.signInWithCredential(credential)
                .addOnSuccessListener {
                    val user = auth.currentUser
                    if (user != null) {
                        val firstName = account.givenName ?: ""
                        val lastName = account.familyName ?: ""
                        val email = account.email ?: ""
                        val googleId = account.id ?: ""

                        val className = if (isStaff) "Staff" else ""
                        val registerNumber = if (isStaff) "Staff" else ""

                        val userData = mapOf(
                            "firstName" to firstName,
                            "lastName" to lastName,
                            "email" to email,
                            "googleId" to googleId,
                            "className" to className,
                            "registerNumber" to registerNumber
                        )

                        db.collection("users").document(uid).set(userData)
                            .addOnSuccessListener {
                                onSave(
                                    User(
                                        id = uid,
                                        firstName = firstName,
                                        lastName = lastName,
                                        email = email,
                                        googleId = googleId,
                                        className = className,
                                        registerNumber = registerNumber
                                    )
                                )
                                Toast.makeText(context, "Signed in and saved!", Toast.LENGTH_SHORT).show()
                            }
                            .addOnFailureListener {
                                Toast.makeText(context, "Firestore save failed: ${it.message}", Toast.LENGTH_SHORT).show()
                            }
                            .addOnCompleteListener {
                                isLoading = false
                            }
                    }
                }
                .addOnFailureListener {
                    isLoading = false
                    Toast.makeText(context, "Auth failed: ${it.message}", Toast.LENGTH_SHORT).show()
                }

        } catch (e: Exception) {
            Toast.makeText(context, "Google Sign-In failed", Toast.LENGTH_SHORT).show()
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (isLoading) {
            CircularProgressIndicator()
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
            ) {
                Text("Profile")
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = {
                        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                            .requestEmail()
                            .requestIdToken("756337817381-b0lfd07f31otlu73ek6l3p54ccp2mdfq.apps.googleusercontent.com")
                            .build()
                        val googleSignInClient = GoogleSignIn.getClient(context, gso)
                        launcher.launch(googleSignInClient.signInIntent)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4285F4)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.AccountCircle, contentDescription = null, tint = Color.White)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Sign in with Google", color = Color.White)
                }

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = { onDismiss() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Gray),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Back", color = Color.White)
                }
            }
        }
    }
}


// Extension function to convert User to Map<String, Any> for Firestore
fun User.toMap(): Map<String, Any> {
    return mapOf(
        "firstName" to firstName,
        "lastName" to lastName,
        "email" to email,
        "className" to className,
        "registerNumber" to registerNumber,
        "googleId" to googleId
    )
}


@Composable
fun DropdownMenuSelector(
    label: String,
    items: List<String>,
    selected: String,
    onItemSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        OutlinedTextField(
            value = selected,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = {
                IconButton(onClick = { expanded = true }) {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = "Select $label")
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item) },
                    onClick = {
                        onItemSelected(item)
                        expanded = false
                    }
                )
            }
        }
    }
}

// Data models

data class User(
    val id: String = "",
    val firstName: String = "",
    val lastName: String = "",
    val email: String = "",
    val className: String = "",
    val registerNumber: String = "",
    val googleId: String = ""
)

data class Staff(
    val name: String,
    val email: String
)


@Composable
fun LocationDropdown(
    locations: List<String>,
    selectedLocation: String,
    onLocationSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier
        .fillMaxWidth()
        .wrapContentSize()) {

        OutlinedTextField(
            value = selectedLocation,
            onValueChange = {},
            readOnly = true,
            label = { Text("Location") },
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true },
            trailingIcon = {
                IconButton(onClick = { expanded = true }) {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Location")
                }
            }
        )

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.fillMaxWidth()
        ) {
            locations.forEach { location ->
                DropdownMenuItem(
                    text = { Text(location) },
                    onClick = {
                        onLocationSelected(location)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun LabBookingScreen(modifier: Modifier = Modifier) {
    val timeSlots = listOf(
        "08:00", "08:20", "08:40", "09:00",
        "09:20", "09:40", "10:00", "10:20",
        "10:40", "11:00", "11:20", "11:40",
        "12:00", "12:20", "12:40", "13:00",
        "13:20", "13:40", "14:00", "14:20",
        "14:40", "15:00", "15:20", "15:40",
        "16:00", "16:20", "16:40", "17:00",
        "17:20", "17:40", "18:00", "18:20"
    )

    val locations = listOf("Research Lab", "Physics Lab", "Chemistry Lab", "Biology Lab")

    var selectedLocation by remember { mutableStateOf(locations.first()) }

    // Store start and end indices of the selection range:
    var selectionStartIndex by remember { mutableStateOf<Int?>(null) }
    var selectionEndIndex by remember { mutableStateOf<Int?>(null) }

    // Helper to check if a slot is selected in the range
    fun isSlotSelected(index: Int): Boolean {
        val start = selectionStartIndex
        val end = selectionEndIndex
        return if (start != null && end != null) {
            index in minOf(start, end)..maxOf(start, end)
        } else {
            start == index
        }
    }

    val context = LocalContext.current

    Column(modifier = modifier.padding(16.dp)) {
        Text("Book a Lab", style = MaterialTheme.typography.titleLarge)

        Spacer(modifier = Modifier.height(12.dp))

        LocationDropdown(
            locations = locations,
            selectedLocation = selectedLocation,
            onLocationSelected = { selectedLocation = it }
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text("Select Time Slot", style = MaterialTheme.typography.titleMedium)

        Spacer(modifier = Modifier.height(12.dp))

        val chunkedSlots = timeSlots.chunked(4) // 4 columns

        Column {
            chunkedSlots.forEachIndexed { rowIndex, rowSlots ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowSlots.forEachIndexed { colIndex, slot ->
                        val slotIndex = rowIndex * 4 + colIndex

                        Button(
                            onClick = {
                                when {
                                    selectionStartIndex == null -> {
                                        // Start new selection range
                                        selectionStartIndex = slotIndex
                                        selectionEndIndex = null
                                    }
                                    selectionEndIndex == null -> {
                                        // Set end of selection range or reset if same slot
                                        selectionEndIndex = if (slotIndex == selectionStartIndex) null else slotIndex
                                    }
                                    else -> {
                                        // Reset to new start slot
                                        selectionStartIndex = slotIndex
                                        selectionEndIndex = null
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isSlotSelected(slotIndex)) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (isSlotSelected(slotIndex)) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(slot)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Button(
            onClick = {
                val startIndex = selectionStartIndex
                val endIndex = selectionEndIndex ?: selectionStartIndex
                if (startIndex != null && endIndex != null) {
                    val startTime = timeSlots[minOf(startIndex, endIndex)]
                    val endTime = timeSlots[maxOf(startIndex, endIndex)]
                    Toast.makeText(context, "Booked $selectedLocation from $startTime to $endTime", Toast.LENGTH_SHORT).show()
                }
            },
            enabled = selectionStartIndex != null,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Confirm Booking")
        }
    }
}

