package com.sstinc.teamx

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

@Composable
fun ProfileScreen(
    uid: String,
    onDismiss: () -> Unit,
    onSave: (User) -> Unit,
    isStaff: Boolean,
    onLogout: () -> Unit
) {
    val db = remember { FirebaseFirestore.getInstance() }
    val auth = FirebaseAuth.getInstance()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isEditing by remember { mutableStateOf(false) }

    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var registerNumber by remember { mutableStateOf("") }
    var userClass by remember { mutableStateOf("") }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deleteInput by remember { mutableStateOf("") }

    // Load user data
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
            .padding(16.dp)
    ) {
        // Top bar with back and edit
        Box(modifier = Modifier.fillMaxWidth()) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.CenterStart)
            ) {
                Icon(Icons.Default.ArrowBack, contentDescription = "Back")
            }

            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Person, contentDescription = "Profile")
                Text(
                    "Profile",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }

            IconButton(
                onClick = { isEditing = !isEditing },
                modifier = Modifier.align(Alignment.CenterEnd)
            ) {
                Icon(
                    if (isEditing) Icons.Default.Check else Icons.Default.Edit,
                    contentDescription = if (isEditing) "Save" else "Edit"
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // User info
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = firstName,
                onValueChange = { if (isEditing) firstName = it },
                label = { Text("First Name") },
                modifier = Modifier.fillMaxWidth(),
                readOnly = !isEditing
            )
            OutlinedTextField(
                value = lastName,
                onValueChange = { if (isEditing) lastName = it },
                label = { Text("Last Name") },
                modifier = Modifier.fillMaxWidth(),
                readOnly = !isEditing
            )
            if (!isStaff) {
                OutlinedTextField(
                    value = registerNumber,
                    onValueChange = { if (isEditing) registerNumber = it },
                    label = { Text("Register Number") },
                    modifier = Modifier.fillMaxWidth(),
                    readOnly = !isEditing
                )
                OutlinedTextField(
                    value = userClass,
                    onValueChange = { if (isEditing) userClass = it },
                    label = { Text("Class") },
                    modifier = Modifier.fillMaxWidth(),
                    readOnly = !isEditing
                )
            }

            // Save changes if exiting edit mode
            if (isEditing) {
                Spacer(modifier = Modifier.height(16.dp))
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
                            .addOnSuccessListener {
                                onSave(user)
                                isEditing = false
                            }
                            .addOnFailureListener { errorMessage = "Failed to save user data" }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text("Save Changes", color = Color.White)
                }
            }
        }

        // Bottom buttons (always visible)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    onLogout()
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("Logout", color = Color.White)
            }

            Button(
                onClick = { showDeleteConfirm = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Color.Red)
            ) {
                Text("Delete My Account", color = Color.White)
            }

            errorMessage?.let { Text(it, color = Color.Red) }
        }
    }

    // Delete confirmation dialog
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

