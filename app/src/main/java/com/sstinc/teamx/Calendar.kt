package com.sstinc.teamx

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Help
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

private val Context.dataStore by preferencesDataStore("calendar_prefs")
private val ADDED_IDS_KEY = stringSetPreferencesKey("added_consultations")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsultationsCalendarScreen(
    currentUser: User,
    isStaff: Boolean,
    db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var consultations by remember { mutableStateOf<List<Consultation>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    val sdf = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }

    var accessToken by remember { mutableStateOf<String?>(null) }
    var googleAccountEmail by remember { mutableStateOf<String?>(null) }

    var showHelpDialog by remember { mutableStateOf(false) }

    // ------------------- Google Sign-In Launcher -------------------
    val googleSignInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
            try {
                val account = task.getResult(ApiException::class.java)
                val scope = "oauth2:https://www.googleapis.com/auth/calendar.events"
                coroutineScope.launch {
                    val token = withContext(Dispatchers.IO) {
                        GoogleAuthUtil.getToken(context, account!!.account!!, scope)
                    }
                    accessToken = token
                    googleAccountEmail = account.email
                    Toast.makeText(context, "Google Sign-in successful", Toast.LENGTH_SHORT).show()
                }
            } catch (e: ApiException) {
                Toast.makeText(context, "Google Sign-in failed: ${e.statusCode}", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "Google Sign-in cancelled", Toast.LENGTH_SHORT).show()
        }
    }

    fun launchGoogleSignIn() {
        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope("https://www.googleapis.com/auth/calendar.events"))
            .build()
        val googleSignInClient = GoogleSignIn.getClient(context, gso)
        googleSignInLauncher.launch(googleSignInClient.signInIntent)
    }

    // ------------------- DataStore -------------------
    val addedToCalendar by context.dataStore.data
        .map { prefs -> prefs[ADDED_IDS_KEY] ?: emptySet() }
        .collectAsState(initial = emptySet())

    suspend fun markAsAdded(consultationId: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[ADDED_IDS_KEY] ?: emptySet()
            prefs[ADDED_IDS_KEY] = current + consultationId
        }
    }

    // ------------------- Add Event -------------------
    suspend fun addEventToGoogleCalendar(consultation: Consultation): Boolean {
        val token = accessToken ?: return false
        val attendeeEmail = googleAccountEmail ?: return false

        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.getDefault())
        val startDateTime = consultation.date ?: return false
        val endDateTime = Date(startDateTime.time + 30 * 60 * 1000)

        val eventJson = """
            {
              "summary": "Consultation with ${consultation.teacher.name}",
              "description": "${consultation.comment}",
              "start": {"dateTime": "${formatter.format(startDateTime)}"},
              "end": {"dateTime": "${formatter.format(endDateTime)}"},
              "attendees": [{"email": "$attendeeEmail"}]
            }
        """.trimIndent()

        return withContext(Dispatchers.IO) {
            try {
                val url = URL("https://www.googleapis.com/calendar/v3/calendars/primary/events")
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Authorization", "Bearer $token")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.outputStream.use { os ->
                    os.write(eventJson.toByteArray(Charsets.UTF_8))
                }
                val success = conn.responseCode in 200..299
                conn.disconnect()
                success
            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
        }
    }

    // ------------------- Load Consultations -------------------
    LaunchedEffect(currentUser.email, isStaff) {
        isLoading = true
        try {
            val query = if (isStaff) {
                db.collection("consultations")
                    .whereEqualTo("teacherEmail", currentUser.email)
                    .whereEqualTo("status", "approved")
            } else {
                db.collection("consultations")
                    .whereEqualTo("student", currentUser.email)
                    .whereEqualTo("status", "approved")
            }

            val snapshot = query.get().await()
            val now = Date()
            val loaded = snapshot.documents.mapNotNull { doc ->
                val teacherName = doc.getString("teacherName") ?: return@mapNotNull null
                val teacherEmail = doc.getString("teacherEmail") ?: return@mapNotNull null
                val dateTimestamp = doc.getTimestamp("date") ?: return@mapNotNull null
                val consultationDate = dateTimestamp.toDate()

                if (consultationDate.before(now)) return@mapNotNull null

                Consultation(
                    id = doc.id,
                    teacher = Staff(teacherName, teacherEmail),
                    date = consultationDate,
                    comment = doc.getString("comment") ?: "",
                    student = doc.getString("student") ?: "",
                    studentUid = doc.getString("studentUid") ?: "",
                    status = doc.getString("status") ?: "pending",
                    reason = doc.getString("reason") ?: "",
                    location = doc.getString("location") ?: ""
                )
            }

            consultations = loaded.sortedBy { it.date }
        } catch (e: Exception) {
            consultations = emptyList()
        }
        isLoading = false
    }


    // ------------------- UI -------------------
    Scaffold (
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        "Calendar",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                },
                navigationIcon = {
                },
                actions = {
                    IconButton(onClick = {showHelpDialog = true}) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .background(
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Help,
                                contentDescription = "Help",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            )
        }
    ){ paddingValues ->
        if (isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (consultations.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No accepted consultations found.")
            }
        } else {
            val grouped = consultations.groupBy { sdf.format(it.date) }
            LazyColumn(contentPadding = paddingValues) {
                grouped.forEach { (dateString, consultationsForDate) ->
                    item {
                        Text(
                            text = dateString,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    items(consultationsForDate) { consultation ->
                        val alreadyAdded = consultation.id in addedToCalendar
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        if (isStaff) consultation.student else consultation.teacher.name,
                                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
                                    )
                                    Text(
                                        text = formatTo12Hour(consultation.date),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (consultation.comment.isNotBlank()) {
                                        Text(
                                            "Note: ${consultation.comment}",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }

                                Button(
                                    onClick = {
                                        if (accessToken == null || googleAccountEmail == null) {
                                            launchGoogleSignIn()
                                        } else {
                                            coroutineScope.launch {
                                                val success = addEventToGoogleCalendar(consultation)
                                                if (success) {
                                                    markAsAdded(consultation.id)
                                                    Toast.makeText(context, "Added to Google Calendar!", Toast.LENGTH_SHORT).show()
                                                } else {
                                                    Toast.makeText(context, "Failed to add event", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                    },
                                    enabled = !alreadyAdded
                                ) {
                                    Icon(Icons.Default.CalendarToday, contentDescription = null)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showHelpDialog) {
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) {
                    Text("Got it!")
                }
            },
            title = {
                Text("Heads up!")
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "This page shows your upcoming approved consultations.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "In order to update them to your calendar, you need to click on the calendar icon and sign in with your Google Account.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Please be assured we will only be using your Google Calendar to add events. " +
                                "We cannot read any of your data at all.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "This feature is completely optional and only necessary if you want to update your Google Calendar directly from the app.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        )
    }
}
