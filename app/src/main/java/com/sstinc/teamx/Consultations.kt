package com.sstinc.teamx


import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.filled.LocationOn
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextAlign
import java.util.Locale


// --- UTILS ---
fun isoFormat(date: Date): String {
    // Use consistent ISO 8601 with timezone explicitly set
    val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.getDefault())
    sdf.timeZone = TimeZone.getTimeZone("Asia/Singapore") // or your timezone
    return sdf.format(date)
}

// --- GOOGLE CALENDAR API CALLS ---

fun formatTo12Hour(date: Date?): String {
    if (date == null) return "N/A"
    val formatter = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
    return formatter.format(date)
}


// --- COMPOSABLE SCREEN ---

@Composable
fun ConsultationsScreen(
    currentUser: User,
    isStaff: Boolean,
    consultations: List<Consultation>,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onCreateConsultation: () -> Unit,
    onEditConsultation: (Consultation, String) -> Unit,
    allUsers: List<User> = emptyList()
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val db = FirebaseFirestore.getInstance()

    var isLoading by remember { mutableStateOf(true) }
    var accessToken by rememberSaveable { mutableStateOf<String?>(null) }
    var showFuture by remember { mutableStateOf(true) }
    var selectedStatus by remember { mutableStateOf("All") }
    val statusOptions = listOf("All", "Pending", "Approved", "Denied")

    // State for showing deny + approve reason dialog
    var denyDialogConsultation by remember { mutableStateOf<Consultation?>(null) }
    var denyReasonText by remember { mutableStateOf("") }
    var approveDialogConsultation by remember { mutableStateOf<Consultation?>(null) }
    var approveCommentText by remember { mutableStateOf("") }
    var buttonsEnabled by remember { mutableStateOf(true) }

    // Google Sign-In launcher for getting token (unchanged)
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
                    Toast.makeText(context, "Google Sign-in successful", Toast.LENGTH_SHORT).show()
                }
            } catch (e: ApiException) {
                Toast.makeText(context, "Google Sign-in failed: ${e.statusCode}", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "Google Sign-in cancelled", Toast.LENGTH_SHORT).show()
        }
    }

    // Filter consultations
    val now = Date()
    val filteredConsultations = consultations.filter { consultation ->
        val isFuture = consultation.date?.after(now) ?: false
        val dateFilter = if (showFuture) isFuture else !isFuture

        val statusFilter = when (selectedStatus) {
            "Pending" -> consultation.status.equals("pending", ignoreCase = true)
            "Approved" -> consultation.status.equals("approved", ignoreCase = true)
            "Denied" -> consultation.status.equals("denied", ignoreCase = true)
            else -> true
        }

        dateFilter && statusFilter
    }

    // Helper to map email to display name
    fun getDisplayName(email: String): String {
        return allUsers.find { it.email == email }?.let { "${it.firstName} ${it.lastName}".trim() }
            ?: email
    }

    fun getStudentInfo(email: String): String? {
        val user = allUsers.find { it.email == email }
        return if (user != null && user.className.isNotBlank() && user.registerNumber.isNotBlank()) {
            "${user.className} • ${user.registerNumber}"
        } else null
    }

    val isDark = isSystemInDarkTheme()
    val cardBg = if (!isDark) Color(0xFFE9E9F0) else Color(0xFF23232B)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (!isDark) Color.White else Color.Black)
            .padding(16.dp)
    ) {
        // Header: Toggle + Request button (unchanged)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { showFuture = !showFuture }) {
                Text(
                    text = if (showFuture) "Show Future" else "Show Previous",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (!isStaff) {
                Button(onClick = onCreateConsultation) {
                    Text("Request Consultation", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DropdownMenuSelector(
                label = "Status",
                items = statusOptions,
                selected = selectedStatus,
                onItemSelected = { selectedStatus = it }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (filteredConsultations.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "No consultations to display",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                // use a stable key to avoid state mismatches
                items(items = filteredConsultations, key = { it.id }) { consultation ->
                    var expanded by remember { mutableStateOf(false) }
                    val isDenied = consultation.status.equals("denied", ignoreCase = true)
                    val isApproved = consultation.status.equals("approved", ignoreCase = true)
                    val isPending = consultation.status.equals("pending", ignoreCase = true)
                    val statusColor = when {
                        isDenied -> Color(0xFFE74C3C)
                        isApproved -> Color(0xFF34C759)
                        else -> Color(0xFFB0B0B0)
                    }
                    val statusText = when {
                        isDenied -> "Denied"
                        isApproved -> "Approved"
                        else -> "Pending"
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = 1.dp,
                                color = Color(0x11000000),
                                shape = RoundedCornerShape(20.dp)
                            )
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { expanded = !expanded }
                            .background(cardBg),
                        color = cardBg,
                        tonalElevation = 0.dp,
                        shadowElevation = 2.dp,
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isStaff) getDisplayName(consultation.student) else getDisplayName(consultation.teacher.name),
                                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp),
                                        color = MaterialTheme.colorScheme.onBackground
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Top)
                                        .padding(start = 8.dp)
                                ) {
                                    Text(
                                        statusText,
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1,
                                        modifier = Modifier
                                            .background(
                                                color = statusColor,
                                                shape = RoundedCornerShape(50)
                                            )
                                            .padding(horizontal = 18.dp, vertical = 6.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                formatTo12Hour(consultation.date),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = "Location",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = consultation.location,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Divider(
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                                thickness = 1.dp,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                            if (!expanded) {
                                if (consultation.comment.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        consultation.comment.take(32) + if (consultation.comment.length > 32) "..." else "",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (expanded) {
                                if (consultation.comment.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        consultation.comment,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (consultation.reason.isNotBlank()) {
                                    val (label, color) = when {
                                        isApproved -> "Reason for Accept:" to Color(0xFF007AFF)
                                        isDenied -> "Reason for Denial:" to Color(0xFFE74C3C)
                                        else -> "Comment:" to MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                        color = color
                                    )
                                    Text(
                                        consultation.reason,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color(0xFFE74C3C),
                                        modifier = Modifier.padding(bottom = 8.dp)
                                    )
                                }
                            }

                            // STAFF CONTROLS for pending consultations
                            if (isStaff && isPending) {
                                Spacer(modifier = Modifier.height(18.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    // Approve: open the approve dialog (not perform approval immediately)
                                    Button(
                                        onClick = {
                                            approveDialogConsultation = consultation
                                            approveCommentText = "" // optionally prefill
                                        },
                                        enabled = buttonsEnabled,
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Approve", modifier = Modifier.padding(vertical = 4.dp, horizontal = 8.dp))
                                    }

                                    Button(
                                        onClick = {
                                            denyDialogConsultation = consultation
                                            denyReasonText = ""
                                        },
                                        enabled = buttonsEnabled,
                                        shape = RoundedCornerShape(50),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE74C3C)),
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Deny", modifier = Modifier.padding(vertical = 4.dp, horizontal = 8.dp)) }
                                }
                            }

                            // STUDENT CONTROLS: (unchanged)
                            if (!isStaff && isPending && consultation.student == currentUser.email) {
                                Spacer(modifier = Modifier.height(18.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    IconButton(
                                        onClick = {
                                            db.collection("consultations").document(consultation.id)
                                                .delete()
                                                .addOnSuccessListener {
                                                    Toast.makeText(context, "Consultation deleted", Toast.LENGTH_SHORT).show()
                                                    onRefresh()
                                                }
                                                .addOnFailureListener {
                                                    Toast.makeText(context, "Failed to delete consultation", Toast.LENGTH_SHORT).show()
                                                }

                                        },
                                        modifier = Modifier
                                            .size(44.dp)
                                            .background(Color(0xFFF2F2F7), shape = RoundedCornerShape(50))
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete Consultation", tint = Color(0xFFE74C3C))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Deny reason dialog (await the update so onRefresh sees the new data)
    if (denyDialogConsultation != null) {
        AlertDialog(
            onDismissRequest = {
                denyDialogConsultation = null
                denyReasonText = ""
            },
            title = { Text("Reason for Denial") },
            text = {
                OutlinedTextField(
                    value = denyReasonText,
                    onValueChange = { denyReasonText = it },
                    label = { Text("Reason") },
                    placeholder = { Text("Enter reason for denying consultation") },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val consultation = denyDialogConsultation
                        if (consultation != null) {
                            buttonsEnabled = false

                            db.collection("consultations").document(consultation.id)
                                .set(
                                    mapOf(
                                        "status" to "denied",
                                        "reason" to denyReasonText.trim()
                                    ),
                                    SetOptions.merge()
                                )
                                .addOnSuccessListener {
                                    Toast.makeText(context, "Consultation denied with reason.", Toast.LENGTH_SHORT).show()
                                    onRefresh()
                                    denyDialogConsultation = null
                                    denyReasonText = ""
                                    buttonsEnabled = true
                                }
                                .addOnFailureListener { e ->
                                    e.printStackTrace()
                                    Toast.makeText(context, "Failed to update consultation: ${e.message}", Toast.LENGTH_SHORT).show()
                                    buttonsEnabled = true
                                }
                        }
                    },
                    enabled = denyReasonText.isNotBlank()
                ) {
                    Text("Submit")
                }
            }
            ,
            dismissButton = {
                TextButton(
                    onClick = {
                        denyDialogConsultation = null
                        denyReasonText = ""
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    // Approve dialog (actual approval + calendar logic is here — unchanged except for naming consistency)
    // Approve dialog (Firestore only, no Google Calendar)
    if (approveDialogConsultation != null) {
        AlertDialog(
            onDismissRequest = {
                approveDialogConsultation = null
                approveCommentText = ""
            },
            title = { Text("Add an optional comment for approval") },
            text = {
                Column {
                    OutlinedTextField(
                        value = approveCommentText,
                        onValueChange = { approveCommentText = it },
                        label = { Text("Comment") },
                        placeholder = { Text("Enter a comment (optional)") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Button(onClick = {
                        val timestamp: Long = approveDialogConsultation?.date?.time
                            ?: System.currentTimeMillis()

                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            data = Uri.parse("content://com.android.calendar/time/$timestamp")
                        }

                        context.startActivity(intent)
                    }) {
                        Text("Check Google Calendar")
                    }
                }

            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val consultation = approveDialogConsultation
                        if (consultation != null) {
                            buttonsEnabled = false
                            coroutineScope.launch {
                                try {
                                    // ✅ Just update Firestore to approved, no Google Calendar
                                    db.collection("consultations").document(consultation.id)
                                        .update(
                                            mapOf(
                                                "status" to "approved",
                                                "comment" to approveCommentText.trim()
                                            )
                                        ).await()

                                    Toast.makeText(context, "Consultation approved.", Toast.LENGTH_SHORT).show()
                                    onRefresh()
                                    approveDialogConsultation = null
                                    approveCommentText = ""
                                } catch (e: Exception) {
                                    e.printStackTrace()
                                    Toast.makeText(context, "Error approving consultation.", Toast.LENGTH_SHORT).show()
                                } finally {
                                    buttonsEnabled = true
                                }
                            }
                        }
                    },
                    enabled = buttonsEnabled
                ) {
                    Text("Approve")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        approveDialogConsultation = null
                        approveCommentText = ""
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateConsultationSheet(
    consultationId: String? = null,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
    currentUser: User,
    teacherList: List<Staff>
) {
    val context = LocalContext.current
    val db = FirebaseFirestore.getInstance()

    var selectedTeacher by remember { mutableStateOf<Staff?>(null) }
    var showTeacherDialog by remember { mutableStateOf(false) }
    var selectedDate by remember { mutableStateOf<Date?>(null) }

    val selectedStartTime = remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val selectedEndTime = remember { mutableStateOf<Pair<Int, Int>?>(null) }

    var location by remember { mutableStateOf("") }
    var comment by remember { mutableStateOf("") }

    val locationOptions = listOf(
        "Outside Staffroom",
        "Classroom (specify in comments)",
        "Outside Labs (Level 1)",
        "Outside Labs (Level 2)",
        "Online",
        "Others (in comments)"
    )

    fun openDatePicker() {
        val cal = Calendar.getInstance()
        DatePickerDialog(
            context,
            { _, y, m, d ->
                cal.set(y, m, d)
                selectedDate = cal.time
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    fun openTimePicker(targetTime: MutableState<Pair<Int, Int>?>) {
        val cal = Calendar.getInstance()
        TimePickerDialog(
            context,
            { _, h, m -> targetTime.value = h to m },
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            true
        ).show()
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(16.dp)) {
            Text(
                if (consultationId == null) "Create Consultation" else "Update Consultation",
                style = MaterialTheme.typography.headlineSmall
            )

            Spacer(Modifier.height(12.dp))

            // Teacher selection
            Button(
                onClick = { showTeacherDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(4.dp)
                    ),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.Transparent),
                shape = RoundedCornerShape(4.dp),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp)
            ) {
                Text(
                    selectedTeacher?.name ?: "Select Teacher",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selectedTeacher != null) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (showTeacherDialog) {
                TeacherSelectionDialog(
                    teacherList = teacherList,
                    onDismiss = { showTeacherDialog = false },
                    onTeacherSelected = { teacher -> selectedTeacher = teacher }
                )
            }

            Spacer(Modifier.height(12.dp))

            // Date picker
            Text("Select Date", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { openDatePicker() }, modifier = Modifier.fillMaxWidth()) {
                Text(selectedDate?.let { SimpleDateFormat("dd/MM/yyyy").format(it) } ?: "Select Date")
            }

            Spacer(Modifier.height(12.dp))

            // Time pickers
            Text("Select Timing", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { openTimePicker(selectedStartTime) }, modifier = Modifier.weight(1f)) {
                    Text(selectedStartTime.value?.let { String.format("%02d:%02d", it.first, it.second) } ?: "Select Start Time")
                }
                OutlinedButton(onClick = { openTimePicker(selectedEndTime) }, modifier = Modifier.weight(1f)) {
                    Text(selectedEndTime.value?.let { String.format("%02d:%02d", it.first, it.second) } ?: "Select End Time")
                }
            }

            Spacer(Modifier.height(8.dp))

            // Display schedule nicely
            if (selectedDate != null && selectedStartTime.value != null && selectedEndTime.value != null) {
                val formattedDate = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(selectedDate!!)
                val formattedTime = String.format(
                    "%02d:%02d - %02d:%02d",
                    selectedStartTime.value!!.first, selectedStartTime.value!!.second,
                    selectedEndTime.value!!.first, selectedEndTime.value!!.second
                )
                Text("Scheduled: $formattedDate, $formattedTime",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary)
            } else {
                Text("Enter your timing!", style = MaterialTheme.typography.bodyMedium)
            }

            Spacer(Modifier.height(12.dp))

            // Location
            DropdownMenuSelector(
                label = "Location",
                items = locationOptions,
                selected = if (location.isBlank()) "Select a location" else location,
                onItemSelected = { location = it }
            )

            Spacer(Modifier.height(12.dp))

            // Comment
            OutlinedTextField(
                value = comment,
                onValueChange = { comment = it },
                label = { Text("Comment (add reasons)") },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(24.dp))

            // Submit button
            Button(
                onClick = {
                    if (selectedTeacher != null && selectedDate != null &&
                        selectedStartTime.value != null && selectedEndTime.value != null
                    ) {
                        val startCal = Calendar.getInstance().apply {
                            time = selectedDate!!
                            set(Calendar.HOUR_OF_DAY, selectedStartTime.value!!.first)
                            set(Calendar.MINUTE, selectedStartTime.value!!.second)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        val endCal = Calendar.getInstance().apply {
                            time = selectedDate!!
                            set(Calendar.HOUR_OF_DAY, selectedEndTime.value!!.first)
                            set(Calendar.MINUTE, selectedEndTime.value!!.second)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }

                        val data = hashMapOf(
                            "teacherName" to selectedTeacher!!.name,
                            "teacherEmail" to selectedTeacher!!.email,
                            "date" to com.google.firebase.Timestamp(startCal.time),
                            "endTime" to com.google.firebase.Timestamp(endCal.time),
                            "comment" to comment,
                            "student" to currentUser.email,
                            "studentUid" to currentUser.id,
                            "status" to "pending",
                            "location" to location
                        )

                        val sendEmail: () -> Unit = {
                            // Format date nicely
                            val formattedDate = SimpleDateFormat("dd MMMM yyyy 'at' hh:mm a", Locale.getDefault())
                                .format(startCal.time)

                            val emailBody = """
                Dear Staff Member,

                You have received a new consultation request from a student.

                Student Details:
                • Email: ${currentUser.email}
                • Register Number: ${currentUser.registerNumber}

                Consultation Details:
                • Date: $formattedDate
                • Location: $location
                • Student's Comment: $comment

                Please review this request and respond accordingly.

                Best regards,
                LabX App
            """.trimIndent()

                            val emailIntent = Intent(Intent.ACTION_SENDTO)
                            val emailUri = Uri.parse("mailto:")
                            emailIntent.data = emailUri
                            emailIntent.putExtra(Intent.EXTRA_EMAIL, arrayOf(selectedTeacher!!.email))
                            emailIntent.putExtra(Intent.EXTRA_SUBJECT, "New Consultation Request")
                            emailIntent.putExtra(Intent.EXTRA_TEXT, emailBody)

                            try {
                                context.startActivity(emailIntent)
                            } catch (e: ActivityNotFoundException) {
                                Toast.makeText(context, "No email app found", Toast.LENGTH_SHORT).show()
                            }
                        }

                        if (consultationId == null) {
                            db.collection("consultations")
                                .add(data)
                                .addOnSuccessListener {
                                    Toast.makeText(context, "Consultation created", Toast.LENGTH_SHORT).show()
                                    sendEmail()
                                    onSuccess()
                                }
                                .addOnFailureListener { e ->
                                    Toast.makeText(context, "Failed to create: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                                }
                        } else {
                            db.collection("consultations")
                                .document(consultationId)
                                .set(data, SetOptions.merge())
                                .addOnSuccessListener {
                                    Toast.makeText(context, "Consultation updated", Toast.LENGTH_SHORT).show()
                                    sendEmail()
                                    onSuccess()
                                }
                                .addOnFailureListener { e ->
                                    Toast.makeText(context, "Failed to update: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                                }
                        }

                        onDismiss()
                    } else {
                        Toast.makeText(context, "Please fill all fields", Toast.LENGTH_SHORT).show()
                    }
                }
                ,
                modifier = Modifier.fillMaxWidth(),
                enabled = selectedTeacher != null && selectedDate != null &&
                        selectedStartTime.value != null && selectedEndTime.value != null
            ) {
                Text(if (consultationId == null) "Create Consultation" else "Update Consultation")
            }
        }
    }
}

@Composable
fun TeacherSelectionDialog(
    teacherList: List<Staff>,
    onDismiss: () -> Unit,
    onTeacherSelected: (Staff) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }

    // Filtered teachers based on search
    val filteredTeachers = remember(searchQuery, teacherList) {
        if (searchQuery.isBlank()) teacherList
        else teacherList.filter { it.name.contains(searchQuery, ignoreCase = true) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("Select Teacher", style = MaterialTheme.typography.headlineSmall)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    singleLine = true
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp)
                ) {
                    if (filteredTeachers.isEmpty()) {
                        item {
                            Text(
                                "No teachers found",
                                modifier = Modifier.padding(8.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(filteredTeachers) { teacher ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onTeacherSelected(teacher)
                                        onDismiss()
                                    }
                                    .padding(vertical = 12.dp, horizontal = 8.dp)
                            ) {
                                Text(
                                    teacher.name,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Divider()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        shape = RoundedCornerShape(16.dp)
    )
}





fun Consultation.toMap(): Map<String, Any> {
    return mapOf(
        "teacherName" to teacher.name,
        "teacherEmail" to teacher.email,
        "date" to date,
        "comment" to comment,
        "student" to student,
        "studentUid" to studentUid,
        "status" to status,
        "reason" to reason,
        "location" to location,
        "endTime" to endtime
    )
}

data class Consultation(
    val id: String = UUID.randomUUID().toString(),
    val teacher: Staff,
    val date: Date,
    val endtime: Date,
    val comment: String,
    val student: String,
    val studentUid: String = "",
    val status: String = "",
    val reason: String = "",
    val location: String = ""
)

