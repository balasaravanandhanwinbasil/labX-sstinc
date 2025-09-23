package com.sstinc.teamx

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.sstinc.teamx.ui.theme.LabXTheme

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
                        .background(MaterialTheme.colorScheme.background)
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

    var isMaintenance by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        db.collection("settings").document("maintenance")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    error.printStackTrace()
                    return@addSnapshotListener
                }
                isMaintenance = snapshot?.getBoolean("value") == true
            }
    }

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
                    registerNumber = it.getString("registerNumber") ?: ""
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

    if (isMaintenance) {
        MaintenanceScreen()
        return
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
        val location = doc.getString("location") ?: ""

        Consultation(
            id = doc.id,
            teacher = Staff(teacherName, teacherEmail),
            date = timestamp,
            comment = comment,
            student = student,
            studentUid = studentUid,
            status = status,
            reason = reason,
            location = location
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
    val db = remember { FirebaseFirestore.getInstance() }
    val auth = FirebaseAuth.getInstance()

    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var registerNumber by remember { mutableStateOf("") }
    var userClass by remember { mutableStateOf("") }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deleteInput by remember { mutableStateOf("") }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // Load user data from Firestore
    LaunchedEffect(uid) {
        db.collection("users").document(uid).get()
            .addOnSuccessListener { document ->
                if (document.exists()) {
                    firstName = document.getString("firstName") ?: ""
                    lastName = document.getString("lastName") ?: ""
                    registerNumber = document.getString("registerNumber") ?: ""
                    userClass = document.getString("className") ?: ""
                }
                isLoading = false
            }
            .addOnFailureListener {
                errorMessage = "Failed to fetch user data"
                isLoading = false
            }
    }

    if (isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back")
            }

            Row(modifier = Modifier.align(Alignment.Center)) {
                Icon(Icons.Default.Person, contentDescription = "Profile")
                Text(
                    "Edit Profile",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            // Trash can button at top-right
            IconButton(
                onClick = { showDeleteConfirm = true },
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Icon(Icons.Default.Delete, contentDescription = "Delete Account", tint = Color.Red)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = firstName,
            onValueChange = { firstName = it },
            label = { Text("First Name") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = lastName,
            onValueChange = { lastName = it },
            label = { Text("Last Name") },
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (!isStaff) {
            OutlinedTextField(
                value = registerNumber,
                onValueChange = { registerNumber = it },
                label = { Text("Register Number") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = userClass,
                onValueChange = { userClass = it },
                label = { Text("Class") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(16.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Button(
                onClick = {
                    val user = User(
                        id = uid,
                        firstName = firstName,
                        lastName = lastName,
                        registerNumber = registerNumber,
                        className = userClass,
                        email = auth.currentUser?.email ?: ""
                    )
                    db.collection("users").document(uid).set(user.toMap())
                        .addOnSuccessListener { onSave(user) }
                        .addOnFailureListener { errorMessage = "Failed to save user data" }
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Save", color = Color.White)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        errorMessage?.let {
            Text(it, color = Color.Red)
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Confirm Deletion", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "This will PERMANENTLY delete your account, including all consultations and data. " +
                                "This action cannot be undone.\n\n" +
                                "To confirm, type DELETE below:"
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = deleteInput,
                        onValueChange = { deleteInput = it },
                        label = { Text("Type DELETE") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (deleteInput == "DELETE") {
                            showDeleteConfirm = false
                            coroutineScope.launch {
                                try {
                                    db.collection("users").document(uid).delete().await()

                                    val consultationsSnapshot = db.collection("consultations")
                                        .whereEqualTo("studentUid", uid)
                                        .get()
                                        .await()
                                    for (doc in consultationsSnapshot.documents) {
                                        db.collection("consultations").document(doc.id).delete()
                                    }

                                    val teacherConsultations = db.collection("consultations")
                                        .whereEqualTo("teacherEmail", auth.currentUser?.email)
                                        .get()
                                        .await()
                                    for (doc in teacherConsultations.documents) {
                                        db.collection("consultations").document(doc.id).delete()
                                    }

                                    auth.currentUser?.delete()?.await()
                                    FirebaseAuth.getInstance().signOut()

                                    Toast.makeText(
                                        context,
                                        "Your account has been deleted",
                                        Toast.LENGTH_LONG
                                    ).show()

                                    onDismiss()
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                    Toast.makeText(
                                        context,
                                        "Failed to delete account: ${e.message}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        } else {
                            Toast.makeText(
                                context,
                                "You must type 'DELETE' to confirm!",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                ) {
                    Text("Delete", color = Color.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}



// Extension function to convert User to Map<String, Any> for Firestore
fun User.toMap(): Map<String, Any> {
    return mapOf(
        "firstName" to firstName,
        "lastName" to lastName,
        "email" to email,
        "className" to className,
        "registerNumber" to registerNumber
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
    val registerNumber: String = ""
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
fun MaintenanceScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Build,
                contentDescription = "Maintenance",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(80.dp)
            )
            Text(
                "LabX is under maintenance!",
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            Text(
                "Sorry for the inconvenience.\nPlease wait while we fix the issue.\n\nThank you for your patience ❤️",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.8f),
                textAlign = TextAlign.Center
            )
        }
    }
}




