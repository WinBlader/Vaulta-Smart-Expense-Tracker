package com.waleed.vaulta.android.feature.home

import android.Manifest
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import android.widget.DatePicker
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.waleed.vaulta.android.R
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.model.CreditOweEntity
import com.waleed.vaulta.android.utils.DisplayNameResolver
import com.waleed.vaulta.android.utils.Utils
import com.waleed.vaulta.android.widget.ContactPickerBottomSheet
import java.util.Calendar

@Composable
fun AddCreditOweDialog(
    initialEntity: CreditOweEntity? = null,
    onDismiss: () -> Unit,
    onLookupContact: (suspend (String) -> com.waleed.vaulta.android.data.model.ContactLookupResult)? = null,
    onSearchUsers: (suspend (String) -> List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult>)? = null,
    onSettle: (() -> Unit)? = null,
    onSave: (personName: String, amount: Double, type: String, note: String?, contact: String?, counterpartyId: String?) -> Unit
) {
    val context = LocalContext.current
    val currentCurrency = CurrencyManager.selectedCurrency.collectAsStateWithLifecycle().value

    // Direction: true = Someone Owes You (CREDIT), false = You Owe Someone (OWE)
    var isSomeoneOwesYou by remember {
        mutableStateOf(initialEntity?.type?.equals("CREDIT", true) ?: true)
    }
    var personName by rememberSaveable(initialEntity?.id) {
        mutableStateOf(initialEntity?.personName ?: "")
    }
    var personContact by rememberSaveable(initialEntity?.id) {
        mutableStateOf(initialEntity?.counterpartyContact ?: "")
    }
    var amount by rememberSaveable(initialEntity?.id) {
        mutableStateOf(initialEntity?.amount?.let { if (it > 0) it.toString() else "" } ?: "")
    }
    var date by remember { mutableStateOf(initialEntity?.createdAt ?: System.currentTimeMillis()) }
    var note by rememberSaveable(initialEntity?.id) { mutableStateOf(initialEntity?.note ?: "") }
    var counterpartyId by rememberSaveable(initialEntity?.id) { mutableStateOf<String?>(initialEntity?.counterpartyId) }
    var pickedFromContactBook by rememberSaveable(initialEntity?.id) { mutableStateOf(false) }
    var isNameEditedManually by rememberSaveable(initialEntity?.id) { mutableStateOf(initialEntity != null) }
    var linkedUserMaskedContact by remember { mutableStateOf<String?>(null) }
    var linkedViaSearchSuggestion by remember { mutableStateOf(false) }
    var contactLookupNonce by remember { mutableIntStateOf(0) }
    var lookupResult by remember { mutableStateOf<com.waleed.vaulta.android.data.model.ContactLookupResult?>(null) }
    var isLookingUp by remember { mutableStateOf(false) }
    var searchSuggestions by remember { mutableStateOf<List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult>>(emptyList()) }
    var isSearchingUsers by remember { mutableStateOf(false) }

    var showContactPicker by remember { mutableStateOf(false) }
    var isSubmitting by remember(initialEntity) { mutableStateOf(false) }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            showContactPicker = true
        } else {
            Toast.makeText(context, "Contacts permission allows picking friends easily. You can still type manually.", Toast.LENGTH_SHORT).show()
        }
    }

    if (showContactPicker) {
        ContactPickerBottomSheet(
            onDismiss = { showContactPicker = false },
            onContactSelected = { cName, cContact ->
                val resolvedFallbackName = cName.trim().ifBlank { cContact.trim() }
                personName = resolvedFallbackName
                personContact = cContact.trim()
                pickedFromContactBook = true
                isNameEditedManually = false
                linkedViaSearchSuggestion = false
                counterpartyId = null
                lookupResult = null
                linkedUserMaskedContact = null
                contactLookupNonce++
            }
        )
    }

    LaunchedEffect(personContact, contactLookupNonce) {
        val trimmed = personContact.trim()
        val isInstantPick = pickedFromContactBook
        pickedFromContactBook = false
        if (linkedViaSearchSuggestion && counterpartyId != null) {
            isLookingUp = false
            return@LaunchedEffect
        }
        if (trimmed.length < 3 || trimmed.contains("*") || onLookupContact == null) {
            if (!trimmed.contains("*")) {
                counterpartyId = null
                lookupResult = null
            }
            isLookingUp = false
            return@LaunchedEffect
        }
        if (!isInstantPick) {
            kotlinx.coroutines.delay(350)
        }
        isLookingUp = true
        val res = onLookupContact(trimmed)
        isLookingUp = false
        if (linkedViaSearchSuggestion && counterpartyId != null) {
            return@LaunchedEffect
        }
        lookupResult = res
        if (res.found && !res.userId.isNullOrBlank()) {
            counterpartyId = res.userId
            val vaultaProfileName = res.displayName?.trim()?.takeIf { !DisplayNameResolver.isPlaceholderName(it) }
            if (vaultaProfileName != null && (isInstantPick || personName.isBlank() || !isNameEditedManually)) {
                personName = vaultaProfileName
            }
        } else {
            counterpartyId = null
        }
    }

    LaunchedEffect(personName, personContact) {
        val query = personName.trim().ifEmpty { personContact.trim() }
        if (query.length < 2 || onSearchUsers == null) {
            searchSuggestions = emptyList()
            isSearchingUsers = false
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(300)
        isSearchingUsers = true
        val results = try {
            onSearchUsers(query)
        } catch (_: Exception) {
            emptyList()
        }
        isSearchingUsers = false
        searchSuggestions = results.filter { it.userId != counterpartyId }
    }

    val calendar = Calendar.getInstance().apply { timeInMillis = date }
    val datePickerDialog = DatePickerDialog(
        context,
        { _: DatePicker, year: Int, month: Int, dayOfMonth: Int ->
            val newCal = Calendar.getInstance()
            newCal.set(year, month, dayOfMonth)
            date = newCal.timeInMillis
        },
        calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH),
        calendar.get(Calendar.DAY_OF_MONTH)
    )

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .fillMaxWidth()
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .background(Color(0xFFF59E0B), shape = RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_credit_owe),
                            contentDescription = "Credit/Owe",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = if (initialEntity != null) "Edit Credit & Owe" else "Credit & Owe",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Direction Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSomeoneOwesYou) Color(0xFFA855F7) else Color.Transparent)
                            .clickable { isSomeoneOwesYou = true }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Owed to You (+)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isSomeoneOwesYou) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (!isSomeoneOwesYou) Color(0xFFEC4899) else Color.Transparent)
                            .clickable { isSomeoneOwesYou = false }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "You Owe (-)",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (!isSomeoneOwesYou) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Person Name Field
                OutlinedTextField(
                    value = personName,
                    onValueChange = {
                        personName = it
                        isNameEditedManually = true
                    },
                    label = { Text("Person Name") },
                    placeholder = { Text("e.g. John Doe, Alex") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Person Contact (Optional for sync) + Pick from Contacts button
                OutlinedTextField(
                    value = personContact,
                    onValueChange = {
                        personContact = it
                        linkedUserMaskedContact = null
                        linkedViaSearchSuggestion = false
                        counterpartyId = null
                        lookupResult = null
                    },
                    label = { Text("Email or Phone (Optional for Sync)") },
                    placeholder = { Text("john@example.com or +1234567890") },
                    trailingIcon = {
                        IconButton(onClick = {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                                showContactPicker = true
                            } else {
                                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                            }
                        }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_profile),
                                contentDescription = "Pick Contact",
                                tint = Color(0xFFF59E0B),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                if (counterpartyId != null && !linkedUserMaskedContact.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF10B981).copy(alpha = 0.15f))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "✓ Vaulta user linked ($linkedUserMaskedContact)",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF10B981)
                        )
                    }
                } else if (isLookingUp) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Checking Vaulta profile...", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (lookupResult != null && personContact.isNotBlank() && !personContact.contains("*")) {
                    Spacer(modifier = Modifier.height(4.dp))
                    if (lookupResult!!.found) {
                        val nameToShow = lookupResult!!.displayName?.takeIf {
                            it.isNotBlank() && !it.equals("Vaulta User", ignoreCase = true)
                        } ?: "Linked Member"
                        Text(
                            text = "✓ Registered on Vaulta ($nameToShow)",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF10B981)
                        )
                    } else {
                        Text(
                            text = "Not registered yet — will auto-sync when they join or add this contact",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                    }
                }

                // Autocomplete dropdown of matching Vaulta users
                if (searchSuggestions.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(6.dp)) {
                            Text(
                                text = "Matching Vaulta Users:",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFF59E0B),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            searchSuggestions.take(4).forEach { userResult ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            personName = userResult.displayName
                                            counterpartyId = userResult.userId
                                            linkedUserMaskedContact = userResult.maskedContact
                                            linkedViaSearchSuggestion = true
                                            searchSuggestions = emptyList()
                                            lookupResult = null
                                        }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.Person,
                                        contentDescription = null,
                                        tint = Color(0xFFF59E0B),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = userResult.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (!userResult.maskedContact.isNullOrBlank()) {
                                            Text(
                                                text = userResult.maskedContact,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.Gray
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Select ✓",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF10B981),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Amount Field
                OutlinedTextField(
                    value = amount,
                    onValueChange = { if (it.all { char -> char.isDigit() || char == '.' }) amount = it },
                    label = { Text("Amount (${currentCurrency.symbol})") },
                    placeholder = { Text("0.00") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Date Picker Row
                OutlinedCard(
                    onClick = { datePickerDialog.show() },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Date: ${Utils.formatDateToHumanReadableForm(date)}",
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_stats),
                            contentDescription = "Pick Date",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Optional Note Field
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (Optional)") },
                    placeholder = { Text("Add a note (optional)") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(20.dp))

                // Buttons
                if (initialEntity != null && initialEntity.status.equals("PENDING", ignoreCase = true) && onSettle != null) {
                    Button(
                        onClick = {
                            if (isSubmitting) return@Button
                            isSubmitting = true
                            try {
                                onSettle()
                                onDismiss()
                            } catch (_: Exception) {
                                isSubmitting = false
                            }
                        },
                        enabled = !isSubmitting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF10B981),
                            disabledContainerColor = Color(0xFF10B981).copy(alpha = 0.6f)
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Settle Up", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "Cancel",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Button(
                        onClick = {
                            if (isSubmitting) return@Button
                            isSubmitting = true
                            val parsedAmount = amount.toDoubleOrNull() ?: 0.0
                            if (parsedAmount <= 0 || (personName.isBlank() && personContact.isBlank())) {
                                isSubmitting = false
                                return@Button
                            }
                            val resolvedPersonName = DisplayNameResolver.resolveDisplayName(
                                fallbackName = personName,
                                fallbackContact = personContact
                            )
                            val typeStr = if (isSomeoneOwesYou) "CREDIT" else "OWE"
                            try {
                                onSave(
                                    resolvedPersonName,
                                    parsedAmount,
                                    typeStr,
                                    note.trim().ifBlank { null },
                                    if (personContact.contains("*")) null else personContact.trim().ifBlank { null },
                                    counterpartyId
                                )
                            } catch (_: Exception) {
                                isSubmitting = false
                            }
                        },
                        enabled = !isSubmitting && (personName.isNotBlank() || personContact.isNotBlank()) && (amount.toDoubleOrNull() ?: 0.0) > 0,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFF59E0B),
                            disabledContainerColor = Color(0xFFF59E0B).copy(alpha = 0.6f)
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "Save",
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

