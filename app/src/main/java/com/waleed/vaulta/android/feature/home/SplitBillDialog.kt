package com.waleed.vaulta.android.feature.home

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.window.DialogProperties
import com.waleed.vaulta.android.R
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.SharedSplitEntity
import com.waleed.vaulta.android.utils.Utils
import java.util.UUID

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.waleed.vaulta.android.widget.ContactPickerBottomSheet

data class SplitParticipant(
    val localKey: String = UUID.randomUUID().toString(),
    val name: String = "",
    val contact: String = "",
    val customAmount: String = "",
    val counterpartyId: String? = null,
    val lookupResult: com.waleed.vaulta.android.data.model.ContactLookupResult? = null,
    val isLookingUp: Boolean = false,
    val linkedUserMaskedContact: String? = null,
    val pickedFromContacts: Boolean = false,
    val nameEditedManually: Boolean = false,
    val lookupNonce: Int = 0,
    val linkedViaSearchSuggestion: Boolean = false
)

@Composable
fun SplitBillDialog(
    currentUserId: String,
    currentUserName: String,
    currentUserContact: String,
    onLookupContact: (suspend (String) -> com.waleed.vaulta.android.data.model.ContactLookupResult)? = null,
    onSearchUsers: (suspend (String) -> List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult>)? = null,
    onDismiss: () -> Unit,
    onSaveSplits: (List<SharedSplitEntity>, ExpenseEntity?) -> Unit
) {
    val context = LocalContext.current
    val currentCurrency = CurrencyManager.selectedCurrency.collectAsStateWithLifecycle().value

    var title by remember { mutableStateOf("") }
    var totalAmountInput by remember { mutableStateOf("") }
    var isEqualSplit by remember { mutableStateOf(true) }
    var includeCreator by remember { mutableStateOf(true) }
    var notes by remember { mutableStateOf("") }

    var showContactPicker by remember { mutableStateOf(false) }
    var activeContactPickerIndex by remember { mutableStateOf(0) }

    // List of other participants
    var participants by remember {
        mutableStateOf(listOf(SplitParticipant(), SplitParticipant()))
    }

    var activeSearchParticipantIndex by remember { mutableStateOf<Int?>(null) }
    var participantSearchSuggestions by remember { mutableStateOf<List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult>>(emptyList()) }
    var isSubmitting by remember { mutableStateOf(false) }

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
                participants = participants.toMutableList().also { list ->
                    if (activeContactPickerIndex < list.size) {
                        val fallbackName = cName.trim().ifBlank { cContact.trim() }
                        list[activeContactPickerIndex] = list[activeContactPickerIndex].copy(
                            name = fallbackName,
                            contact = cContact.trim(),
                            counterpartyId = null,
                            lookupResult = null,
                            linkedUserMaskedContact = null,
                            pickedFromContacts = true,
                            nameEditedManually = false,
                            linkedViaSearchSuggestion = false,
                            lookupNonce = list[activeContactPickerIndex].lookupNonce + 1
                        )
                    }
                }
            }
        )
    }

    val totalAmount = totalAmountInput.toDoubleOrNull() ?: 0.0

    // Equal mode share calculation
    val totalPeople = participants.size + (if (includeCreator) 1 else 0)
    val equalSharePerPerson = if (totalPeople > 0 && totalAmount > 0) totalAmount / totalPeople else 0.0

    // Custom mode total sum check
    val participantsCustomSum = participants.sumOf { it.customAmount.toDoubleOrNull() ?: 0.0 }
    val creatorCustomShare = if (includeCreator) (totalAmount - participantsCustomSum).coerceAtLeast(0.0) else 0.0

    val isCustomBalanced = if (isEqualSplit) {
        totalAmount > 0
    } else {
        totalAmount > 0 && Math.abs(participantsCustomSum + (if (includeCreator) creatorCustomShare else 0.0) - totalAmount) < 0.01
    }

    val isValid = title.isNotBlank() &&
            totalAmount > 0 &&
            participants.isNotEmpty() &&
            participants.all { it.name.isNotBlank() || it.contact.isNotBlank() } &&
            isCustomBalanced

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.92f)
                .padding(vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .background(Color(0xFF6366F1), shape = RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_credit_owe),
                            contentDescription = "Split Bill",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Split Bill",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Split group expense & sync with members",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Scrollable content
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Title input
                    item {
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            label = { Text("Bill / Event Title") },
                            placeholder = { Text("e.g. Dinner at Olive, Goa Trip") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    // Total Amount input
                    item {
                        OutlinedTextField(
                            value = totalAmountInput,
                            onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) totalAmountInput = it },
                            label = { Text("Total Bill Amount (${currentCurrency.symbol})") },
                            placeholder = { Text("0.00") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    // Split Mode Selector: Equal vs Custom
                    item {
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
                                    .background(if (isEqualSplit) Color(0xFF6366F1) else Color.Transparent)
                                    .clickable { isEqualSplit = true }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Equal Split",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isEqualSplit) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (!isEqualSplit) Color(0xFF6366F1) else Color.Transparent)
                                    .clickable { isEqualSplit = false }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Custom Split",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (!isEqualSplit) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    // Include Creator's Share Toggle
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Include my share in bill",
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (includeCreator) {
                                            val share = if (isEqualSplit) equalSharePerPerson else creatorCustomShare
                                            "Your personal expense: ${Utils.formatCurrency(share, currentCurrency)}"
                                        } else {
                                            "You paid on behalf of others only"
                                        },
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = includeCreator,
                                    onCheckedChange = { includeCreator = it }
                                )
                            }
                        }
                    }

                    // Participants Header & Add Button
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Participants (${participants.size})",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            TextButton(
                                onClick = {
                                    participants = participants + SplitParticipant()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Add Person", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // List of Participants
                    itemsIndexed(
                        items = participants,
                        key = { _, p -> p.localKey }
                    ) { index, participant ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Person ${index + 1}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF6366F1)
                                    )
                                    if (participants.size > 1) {
                                        IconButton(
                                            onClick = {
                                                participants = participants.toMutableList().also { it.removeAt(index) }
                                            },
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Remove",
                                                tint = Color.Red.copy(alpha = 0.7f),
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(6.dp))

                                OutlinedTextField(
                                    value = participant.name,
                                    onValueChange = { newName ->
                                        participants = participants.toMutableList().also {
                                            it[index] = it[index].copy(name = newName, nameEditedManually = true)
                                        }
                                    },
                                    label = { Text("Name (Required)") },
                                    placeholder = { Text("e.g. Sarah, Bob") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp)
                                )

                                Spacer(modifier = Modifier.height(6.dp))

                                OutlinedTextField(
                                    value = participant.contact,
                                    onValueChange = { newContact ->
                                        participants = participants.toMutableList().also { list ->
                                            val targetIdx = list.indexOfFirst { it.localKey == participant.localKey }
                                            if (targetIdx >= 0) {
                                                list[targetIdx] = list[targetIdx].copy(
                                                    contact = newContact,
                                                    linkedUserMaskedContact = null,
                                                    linkedViaSearchSuggestion = false,
                                                    counterpartyId = null,
                                                    lookupResult = null
                                                )
                                            }
                                        }
                                    },
                                    label = { Text("Email or Phone (Optional for Sync)") },
                                    placeholder = { Text("bob@example.com or +1234567890") },
                                    trailingIcon = {
                                        IconButton(onClick = {
                                            activeContactPickerIndex = index
                                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                                                showContactPicker = true
                                            } else {
                                                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                                            }
                                        }) {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_profile),
                                                contentDescription = "Pick Contact",
                                                tint = Color(0xFF6366F1),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(8.dp)
                                )

                                LaunchedEffect(participant.localKey, participant.contact, participant.lookupNonce) {
                                    val trimmed = participant.contact.trim()
                                    val isInstantPick = participant.pickedFromContacts
                                    if (participant.linkedViaSearchSuggestion && participant.counterpartyId != null) {
                                        return@LaunchedEffect
                                    }
                                    if (trimmed.length < 3 || trimmed.contains("*") || onLookupContact == null) {
                                        if (!trimmed.contains("*")) {
                                            participants = participants.toMutableList().also { list ->
                                                val targetIdx = list.indexOfFirst { it.localKey == participant.localKey }
                                                if (targetIdx >= 0) {
                                                    val cur = list[targetIdx]
                                                    if (!cur.linkedViaSearchSuggestion && (cur.lookupResult != null || cur.counterpartyId != null || cur.isLookingUp || cur.pickedFromContacts)) {
                                                        list[targetIdx] = cur.copy(
                                                            lookupResult = null,
                                                            counterpartyId = null,
                                                            isLookingUp = false,
                                                            pickedFromContacts = false
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        return@LaunchedEffect
                                    }
                                    if (!isInstantPick) {
                                        kotlinx.coroutines.delay(350)
                                    }
                                    participants = participants.toMutableList().also { list ->
                                        val targetIdx = list.indexOfFirst { it.localKey == participant.localKey }
                                        if (targetIdx >= 0 && !list[targetIdx].linkedViaSearchSuggestion) {
                                            list[targetIdx] = list[targetIdx].copy(isLookingUp = true, pickedFromContacts = false)
                                        }
                                    }
                                    val result = onLookupContact(trimmed)
                                    participants = participants.toMutableList().also { list ->
                                        val targetIdx = list.indexOfFirst { it.localKey == participant.localKey }
                                        if (targetIdx >= 0) {
                                            val current = list[targetIdx]
                                            if (current.linkedViaSearchSuggestion && current.counterpartyId != null) {
                                                list[targetIdx] = current.copy(isLookingUp = false, pickedFromContacts = false)
                                            } else {
                                                val realVaultaName = result.displayName?.trim()
                                                    ?.takeIf { !com.waleed.vaulta.android.utils.DisplayNameResolver.isPlaceholderName(it) }
                                                val newName = if (result.found && realVaultaName != null &&
                                                    (isInstantPick || current.name.isBlank() || !current.nameEditedManually)
                                                ) {
                                                    realVaultaName
                                                } else {
                                                    current.name
                                                }
                                                list[targetIdx] = current.copy(
                                                    name = newName,
                                                    counterpartyId = if (result.found) result.userId else null,
                                                    lookupResult = result,
                                                    isLookingUp = false,
                                                    pickedFromContacts = false
                                                )
                                            }
                                        }
                                    }
                                }

                                if (participant.counterpartyId != null && !participant.linkedUserMaskedContact.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(0xFF10B981).copy(alpha = 0.15f))
                                            .padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = "✓ Vaulta user linked (${participant.linkedUserMaskedContact})",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFF10B981)
                                        )
                                    }
                                } else if (participant.isLookingUp) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Checking Vaulta profile...", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                } else if (participant.lookupResult != null && participant.contact.isNotBlank() && !participant.contact.contains("*")) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    if (participant.lookupResult.found) {
                                        val nameToShow = participant.lookupResult.displayName?.takeIf {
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

                                LaunchedEffect(participant.name, participant.contact) {
                                    val query = participant.name.trim().ifEmpty { participant.contact.trim() }
                                    if (query.length < 2 || onSearchUsers == null) {
                                        if (activeSearchParticipantIndex == index) {
                                            participantSearchSuggestions = emptyList()
                                            activeSearchParticipantIndex = null
                                        }
                                        return@LaunchedEffect
                                    }
                                    kotlinx.coroutines.delay(300)
                                    val results = try {
                                        onSearchUsers(query)
                                    } catch (_: Exception) {
                                        emptyList()
                                    }
                                    if (results.isNotEmpty()) {
                                        activeSearchParticipantIndex = index
                                        participantSearchSuggestions = results.filter { it.userId != currentUserId && it.userId != participant.counterpartyId }
                                    }
                                }

                                if (activeSearchParticipantIndex == index && participantSearchSuggestions.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(6.dp)) {
                                            Text(
                                                text = "Matching Vaulta Users:",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color(0xFF6366F1),
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                            participantSearchSuggestions.take(4).forEach { userResult ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .clickable {
                                                            participants = participants.toMutableList().also { list ->
                                                                val targetIdx = list.indexOfFirst { it.localKey == participant.localKey }
                                                                if (targetIdx >= 0) {
                                                                    list[targetIdx] = list[targetIdx].copy(
                                                                        name = userResult.displayName,
                                                                        counterpartyId = userResult.userId,
                                                                        linkedUserMaskedContact = userResult.maskedContact,
                                                                        linkedViaSearchSuggestion = true,
                                                                        isLookingUp = false,
                                                                        lookupResult = null
                                                                    )
                                                                }
                                                            }
                                                            participantSearchSuggestions = emptyList()
                                                            activeSearchParticipantIndex = null
                                                        }
                                                        .padding(horizontal = 6.dp, vertical = 5.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Icon(
                                                        Icons.Default.Person,
                                                        contentDescription = null,
                                                        tint = Color(0xFF6366F1),
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = userResult.displayName,
                                                            style = MaterialTheme.typography.bodySmall,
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

                                if (isEqualSplit) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Share: ${Utils.formatCurrency(equalSharePerPerson, currentCurrency)}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                } else {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    OutlinedTextField(
                                        value = participant.customAmount,
                                        onValueChange = { newAmt ->
                                            if (newAmt.all { c -> c.isDigit() || c == '.' }) {
                                                participants = participants.toMutableList().also {
                                                    it[index] = it[index].copy(customAmount = newAmt)
                                                }
                                            }
                                        },
                                        label = { Text("Their Share (${currentCurrency.symbol})") },
                                        placeholder = { Text("0.00") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Optional Notes
                    item {
                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            label = { Text("Notes (Optional)") },
                            placeholder = { Text("Add payment or split details") },
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (isSubmitting) return@Button
                            isSubmitting = true
                            if (!isValid) {
                                isSubmitting = false
                                return@Button
                            }
                            val groupId = UUID.randomUUID().toString()
                            val now = System.currentTimeMillis()

                            val splitEntities = participants.map { p ->
                                val splitAmt = if (isEqualSplit) {
                                    equalSharePerPerson
                                } else {
                                    p.customAmount.toDoubleOrNull() ?: 0.0
                                }

                                    val resolvedParticipantName = com.waleed.vaulta.android.utils.DisplayNameResolver.resolveDisplayName(
                                        fallbackName = p.name,
                                        fallbackContact = p.contact
                                    )
                                    SharedSplitEntity(
                                        id = UUID.randomUUID().toString(),
                                        groupId = groupId,
                                        title = title.trim(),
                                        totalAmount = totalAmount,
                                        splitAmount = splitAmt,
                                        creatorId = currentUserId,
                                        creatorName = currentUserName,
                                        creatorContact = com.waleed.vaulta.android.utils.DisplayNameResolver.normalizeContact(currentUserContact)
                                            ?: currentUserContact.ifBlank { null },
                                        counterpartyId = p.counterpartyId,
                                        counterpartyName = resolvedParticipantName,
                                        counterpartyContact = if (p.contact.contains("*")) null else {
                                            com.waleed.vaulta.android.utils.DisplayNameResolver.normalizeContact(p.contact)
                                                ?: p.contact.trim().ifBlank { null }
                                        },
                                        direction = "OWED_TO_CREATOR",
                                        status = "PENDING",
                                        timestamp = now,
                                        notes = notes.trim().ifBlank { null }
                                    )
                            }

                            val creatorShare = if (includeCreator) {
                                if (isEqualSplit) equalSharePerPerson else creatorCustomShare
                            } else 0.0

                            val creatorExpense = if (includeCreator && creatorShare > 0.0) {
                                ExpenseEntity(
                                    id = (UUID.randomUUID().toString().hashCode() and 0x7FFFFFFF),
                                    title = "${title.trim()} (My Share)",
                                    amount = creatorShare,
                                    date = Utils.formatDateToHumanReadableForm(now),
                                    type = "Expense",
                                    userId = currentUserId,
                                    note = "Personal share of split bill: ${title.trim()}"
                                )
                            } else null

                            try {
                                onSaveSplits(splitEntities, creatorExpense)
                            } catch (_: Exception) {
                                isSubmitting = false
                            }
                        },
                        enabled = isValid && !isSubmitting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF6366F1),
                            disabledContainerColor = Color(0xFF6366F1).copy(alpha = 0.6f)
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Split & Save", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}
