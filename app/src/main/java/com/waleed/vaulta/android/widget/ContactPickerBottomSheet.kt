package com.waleed.vaulta.android.widget

import android.content.Context
import android.provider.ContactsContract
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.waleed.vaulta.android.utils.PhoneNumberNormalizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DeviceContact(
    val id: String,
    val name: String,
    val phone: String? = null,
    val email: String? = null
) {
    val primaryIdentifier: String
        get() = phone?.takeIf { it.isNotBlank() } ?: email?.takeIf { it.isNotBlank() } ?: ""
}

private data class PhoneCandidate(
    val number: String,
    val comparableKey: String,
    val weight: Int
)

private data class MutableContactAccumulator(
    val id: String,
    var displayName: String = "",
    val phones: LinkedHashMap<String, PhoneCandidate> = linkedMapOf(),
    var primaryEmail: String? = null,
    var primaryEmailWeight: Int = -1
)

private fun cleanPickedPhoneNumber(raw: String?): String? {
    val stripped = PhoneNumberNormalizer.stripFormatting(raw)
    if (stripped.isBlank()) return null
    val digits = PhoneNumberNormalizer.extractDigits(stripped)
    if (digits.isBlank()) return null
    return PhoneNumberNormalizer.normalizeForProfileStorage(stripped) ?: stripped
}

suspend fun fetchDeviceContacts(context: Context): List<DeviceContact> = withContext(Dispatchers.IO) {
    val byId = linkedMapOf<String, MutableContactAccumulator>()
    try {
        val resolver = context.contentResolver

        // 1. Base contacts table gives guaranteed DISPLAY_NAME_PRIMARY per CONTACT_ID
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY
            ),
            null,
            null,
            "${ContactsContract.Contacts.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(ContactsContract.Contacts._ID)
            val nameCol = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
            while (cursor.moveToNext()) {
                val id = if (idCol >= 0) cursor.getString(idCol)?.trim().orEmpty() else ""
                val name = if (nameCol >= 0) cursor.getString(nameCol)?.trim().orEmpty() else ""
                if (id.isNotBlank()) {
                    byId[id] = MutableContactAccumulator(id = id, displayName = name)
                }
            }
        }

        // 2. Query phone numbers (preferring IS_SUPER_PRIMARY / IS_PRIMARY / TYPE_MOBILE, retaining distinct numbers)
        resolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.TYPE,
                ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.IS_PRIMARY
            ),
            null,
            null,
            null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val nameCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
            val numCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val typeCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
            val superCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY)
            val primCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.IS_PRIMARY)
            while (cursor.moveToNext()) {
                val id = if (idCol >= 0) cursor.getString(idCol)?.trim().orEmpty() else ""
                if (id.isBlank()) continue
                val name = if (nameCol >= 0) cursor.getString(nameCol)?.trim().orEmpty() else ""
                val rawNum = if (numCol >= 0) cursor.getString(numCol) else null
                val cleanNum = cleanPickedPhoneNumber(rawNum) ?: continue
                val comparableKey = PhoneNumberNormalizer.toComparableKey(cleanNum).ifBlank { cleanNum }
                val phoneType = if (typeCol >= 0) cursor.getInt(typeCol) else -1
                val isSuper = if (superCol >= 0) cursor.getInt(superCol) else 0
                val isPrim = if (primCol >= 0) cursor.getInt(primCol) else 0
                val weight = (if (isSuper > 0) 4 else 0) +
                    (if (isPrim > 0) 2 else 0) +
                    (if (phoneType == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) 1 else 0)

                val acc = byId.getOrPut(id) { MutableContactAccumulator(id = id, displayName = name) }
                if (acc.displayName.isBlank() && name.isNotBlank()) {
                    acc.displayName = name
                }
                val existing = acc.phones[comparableKey]
                if (existing == null || weight > existing.weight) {
                    acc.phones[comparableKey] = PhoneCandidate(
                        number = cleanNum,
                        comparableKey = comparableKey,
                        weight = weight
                    )
                }
            }
        }

        // 3. Query emails as fallback / secondary identifier for each CONTACT_ID
        resolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Email.CONTACT_ID,
                ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Email.ADDRESS,
                ContactsContract.CommonDataKinds.Email.IS_SUPER_PRIMARY,
                ContactsContract.CommonDataKinds.Email.IS_PRIMARY
            ),
            null,
            null,
            null
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.CONTACT_ID)
            val nameCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY)
            val emailCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.ADDRESS)
            val superCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.IS_SUPER_PRIMARY)
            val primCol = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.IS_PRIMARY)
            while (cursor.moveToNext()) {
                val id = if (idCol >= 0) cursor.getString(idCol)?.trim().orEmpty() else ""
                if (id.isBlank()) continue
                val name = if (nameCol >= 0) cursor.getString(nameCol)?.trim().orEmpty() else ""
                val cleanEmail = if (emailCol >= 0) cursor.getString(emailCol)?.trim()?.lowercase().orEmpty() else ""
                if (cleanEmail.isBlank()) continue
                val isSuper = if (superCol >= 0) cursor.getInt(superCol) else 0
                val isPrim = if (primCol >= 0) cursor.getInt(primCol) else 0
                val weight = when {
                    isSuper > 0 -> 2
                    isPrim > 0 -> 1
                    else -> 0
                }
                val acc = byId.getOrPut(id) { MutableContactAccumulator(id = id, displayName = name) }
                if (acc.displayName.isBlank() && name.isNotBlank()) {
                    acc.displayName = name
                }
                if (weight > acc.primaryEmailWeight) {
                    acc.primaryEmail = cleanEmail
                    acc.primaryEmailWeight = weight
                }
            }
        }
    } catch (e: Exception) {
        Log.e("ContactPicker", "Error querying contacts: ${e.message}")
    }

    byId.values
        .flatMap { acc ->
            val sortedPhones = acc.phones.values.sortedByDescending { it.weight }
            if (sortedPhones.isNotEmpty()) {
                sortedPhones.mapIndexed { idx, candidate ->
                    val resolvedName = acc.displayName.ifBlank { candidate.number }
                    DeviceContact(
                        id = "${acc.id}_p$idx",
                        name = resolvedName,
                        phone = candidate.number,
                        email = if (idx == 0) acc.primaryEmail else null
                    )
                }
            } else if (!acc.primaryEmail.isNullOrBlank()) {
                val resolvedName = acc.displayName.ifBlank { acc.primaryEmail!!.substringBefore("@") }
                listOf(
                    DeviceContact(
                        id = acc.id,
                        name = resolvedName,
                        phone = null,
                        email = acc.primaryEmail
                    )
                )
            } else {
                emptyList()
            }
        }
        .sortedBy { it.name.lowercase() }
}

@Composable
fun ContactPickerBottomSheet(
    onDismiss: () -> Unit,
    onContactSelected: (name: String, contactIdentifier: String) -> Unit
) {
    val context = LocalContext.current
    var contacts by remember { mutableStateOf<List<DeviceContact>>(emptyList()) }
    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        contacts = fetchDeviceContacts(context)
        isLoading = false
    }

    val filteredContacts = remember(searchQuery, contacts) {
        if (searchQuery.isBlank()) {
            contacts
        } else {
            val q = searchQuery.trim().lowercase()
            contacts.filter {
                it.name.lowercase().contains(q) ||
                    (it.phone?.lowercase()?.contains(q) == true) ||
                    (it.email?.lowercase()?.contains(q) == true)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.85f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* Catch clicks inside the bottom sheet surface so it doesn't dismiss */ },
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Pick Contact",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Select from device contacts for split or credit",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close")
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Search Bar
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search by name or number...") },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    if (isLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                        }
                    } else if (filteredContacts.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (contacts.isEmpty()) "No device contacts found" else "No matching contacts",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 14.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredContacts, key = { it.id }) { contact ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            val chosenIdentifier = contact.primaryIdentifier
                                            val chosenName = contact.name.ifBlank { chosenIdentifier }
                                            onContactSelected(chosenName, chosenIdentifier)
                                            onDismiss()
                                        },
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF6366F1).copy(alpha = 0.15f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Default.Person,
                                                contentDescription = null,
                                                tint = Color(0xFF6366F1),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = contact.name,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            val subtitle = contact.primaryIdentifier
                                            if (subtitle.isNotBlank()) {
                                                Text(
                                                    text = subtitle,
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}
