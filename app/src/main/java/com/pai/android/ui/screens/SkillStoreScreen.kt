package com.pai.android.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.pai.android.R
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.pai.android.agent.skills.ExternalSkillRepository
import com.pai.android.agent.skills.SkillIndexEntry
import com.pai.android.agent.skills.SkillManifest
import com.pai.android.ui.theme.PaiAmbientBackground
import com.pai.android.ui.theme.PaiCard
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillStoreScreen(navController: NavHostController) {
    val context = LocalContext.current
    val activity = context as? android.app.Activity
    val hiltEntry = remember(activity) {
        activity?.let {
            try {
                EntryPointAccessors.fromApplication(
                    it.applicationContext, SkillStoreEntryPoint::class.java
                )
            } catch (e: Exception) { null }
        }
    }
    val repository = hiltEntry?.externalSkillRepository
    val scratchSkill = hiltEntry?.pythonScratchSkill

    var available by remember { mutableStateOf<List<SkillIndexEntry>>(emptyList()) }
    var installed by remember { mutableStateOf<List<SkillManifest>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var deletingSkill by remember { mutableStateOf<SkillManifest?>(null) }
    var reviewSkill by remember { mutableStateOf<SkillManifest?>(null) }
    var reviewCode by remember { mutableStateOf<String?>(null) }
    var reviewError by remember { mutableStateOf<String?>(null) }
    var reviewBusy by remember { mutableStateOf(false) }
    var scratchEntries by remember {
        mutableStateOf<List<com.pai.android.agent.skills.PythonScratchSkill.ScratchEntry>>(emptyList())
    }
    var scratchView by remember {
        mutableStateOf<com.pai.android.agent.skills.PythonScratchSkill.ScratchEntry?>(null)
    }
    var scratchCode by remember { mutableStateOf<String?>(null) }
    val reviewErrorFallback = stringResource(R.string.skill_store_review_error)
    val scope = rememberCoroutineScope()

    var refreshTrigger by remember { mutableStateOf(0) }

    LaunchedEffect(refreshTrigger) {
        repository?.let {
            it.refreshLocalSkills()
            installed = it.getInstalledSkills()
            available = it.fetchAvailableSkills()
            loading = false
        }
    }

    LaunchedEffect(reviewSkill?.id) {
        reviewCode = reviewSkill?.let { skill -> repository?.readSkillCode(skill) }
    }

    LaunchedEffect(refreshTrigger, scratchSkill) {
        scratchEntries = scratchSkill?.entries().orEmpty()
    }

    LaunchedEffect(scratchView?.id) {
        scratchCode = scratchView?.let { entry -> scratchSkill?.read(entry.id) }
    }

    // Диалог подтверждения удаления
    if (deletingSkill != null) {
        AlertDialog(
            onDismissRequest = { deletingSkill = null },
            title = { Text(stringResource(R.string.skill_store_delete_title)) },
            text = { Text(stringResource(R.string.skill_store_delete_message, deletingSkill!!.name)) },
            confirmButton = {
                TextButton(onClick = {
                    val skill = deletingSkill!!
                    deletingSkill = null
                    scope.launch {
                        repository?.removeInstalledSkill(skill.id)
                        installed = repository?.getInstalledSkills() ?: emptyList()
                        available = repository?.fetchAvailableSkills() ?: emptyList()
                    }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deletingSkill = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    reviewSkill?.let { skill ->
        SkillReviewDialog(
            skill = skill,
            code = reviewCode,
            busy = reviewBusy,
            error = reviewError,
            onEnable = {
                reviewBusy = true
                reviewError = null
                scope.launch {
                    val result = repository?.reviewAndEnable(skill.id)
                    reviewBusy = false
                    if (result?.success == true) {
                        installed = repository?.getInstalledSkills() ?: emptyList()
                        reviewSkill = null
                    } else {
                        reviewError = result?.message ?: reviewErrorFallback
                    }
                }
            },
            onDisable = {
                scope.launch {
                    repository?.toggleSkill(skill.id, false)
                    installed = repository?.getInstalledSkills() ?: emptyList()
                    reviewSkill = null
                }
            },
            onDismiss = { if (!reviewBusy) reviewSkill = null }
        )
    }

    scratchView?.let { entry ->
        AlertDialog(
            onDismissRequest = { scratchView = null },
            title = { Text(stringResource(R.string.skill_store_scratch_title) + ": " + entry.id) },
            text = {
                Column(
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(
                            text = scratchCode ?: "…",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = entry.id
                    scratchView = null
                    scratchCode = null
                    scope.launch {
                        scratchSkill?.discardById(id)
                        scratchEntries = scratchSkill?.entries().orEmpty()
                    }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { scratchView = null }) {
                    Text(stringResource(R.string.skill_store_close))
                }
            }
        )
    }

    PaiAmbientBackground {
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.skill_store_title)) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { refreshTrigger++ }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.close))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                )
            )
        }
    ) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(16.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text(stringResource(R.string.skill_store_available), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                }

                if (available.isEmpty()) {
                    item {
                        Text(stringResource(R.string.skill_store_no_available), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                items(available) { entry ->
                    val isInstalled = installed.any { it.id == entry.id }
                    val isInstalling = installingId == entry.id
                    SkillStoreCard(
                        entry = entry,
                        isInstalled = isInstalled,
                        isInstalling = isInstalling,
                        onInstall = {
                            installingId = entry.id
                            scope.launch {
                                val manifest = repository?.fetchManifest(entry.manifest_url)
                                if (manifest != null) {
                                    repository?.saveInstalledSkill(manifest)
                                    installed = repository?.getInstalledSkills() ?: emptyList()
                                }
                                installingId = null
                            }
                        }
                    )
                }

                item {
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.skill_store_builtin), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                }
                
                item {
                    var pyEnabled by remember { mutableStateOf(com.pai.android.agent.skills.PythonSkill.enabled) }
                    BuiltinSkillCard(
                        name = stringResource(R.string.skill_store_python_name),
                        description = stringResource(R.string.skill_store_python_desc),
                        version = "1.0",
                        enabled = pyEnabled,
                        onToggle = {
                            pyEnabled = !pyEnabled
                            com.pai.android.agent.skills.PythonSkill.enabled = pyEnabled
                        }
                    )
                }

                item {
                    var homeEnabled by remember { mutableStateOf(com.pai.android.agent.skills.HomeSkill.enabled) }
                    BuiltinSkillCard(
                        name = stringResource(R.string.skill_store_home_name),
                        description = stringResource(R.string.skill_store_home_desc),
                        version = "1.0",
                        enabled = homeEnabled,
                        onToggle = {
                            homeEnabled = !homeEnabled
                            com.pai.android.agent.skills.HomeSkill.setEnabled(context, homeEnabled)
                        }
                    )
                }

                item {
                    var emailEnabled by remember { mutableStateOf(com.pai.android.agent.skills.EmailSkill.enabled) }
                    var showEmailDialog by remember { mutableStateOf(false) }
                    BuiltinSkillCard(
                        name = stringResource(R.string.skill_store_email_name),
                        description = stringResource(R.string.skill_store_email_desc),
                        version = "1.0",
                        enabled = emailEnabled,
                        onToggle = {
                            emailEnabled = !emailEnabled
                            com.pai.android.agent.skills.EmailSkill.enabled = emailEnabled
                        },
                        onConfigure = { showEmailDialog = true }
                    )
                    if (showEmailDialog) {
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        val emSkill = remember { com.pai.android.agent.skills.EmailSkill(ctx) }
                        EmailAccountsDialog(emailSkill = emSkill, onDismiss = { showEmailDialog = false })
                    }
                }

                item {
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.skill_store_installed_header), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                }

                if (installed.isEmpty()) {
                    item {
                        Text(stringResource(R.string.skill_store_no_installed), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                items(installed) { skill ->
                    InstalledSkillCard(
                        skill = skill,
                        onToggle = {
                            if (skill.enabled) {
                                scope.launch {
                                    repository?.toggleSkill(skill.id, false)
                                    installed = repository?.getInstalledSkills() ?: emptyList()
                                }
                            } else {
                                // Включение только после просмотра кода.
                                reviewSkill = skill
                                reviewCode = null
                                reviewError = null
                                reviewBusy = false
                            }
                        },
                        onReview = {
                            reviewSkill = skill
                            reviewCode = null
                            reviewError = null
                            reviewBusy = false
                        },
                        onRemove = {
                            deletingSkill = skill
                        }
                    )
                }

                item {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(R.string.skill_store_scratch_header),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(8.dp))
                }

                if (scratchEntries.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.skill_store_scratch_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(scratchEntries) { entry ->
                    PaiCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.id, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${entry.size} B",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = {
                                scratchView = entry
                                scratchCode = null
                            }) {
                                Text(
                                    stringResource(R.string.skill_store_code),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    scratchSkill?.discardById(entry.id)
                                    scratchEntries = scratchSkill?.entries().orEmpty()
                                }
                            }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.delete),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun BuiltinSkillCard(
    name: String,
    description: String,
    version: String,
    enabled: Boolean,
    onToggle: () -> Unit,
    onConfigure: (() -> Unit)? = null
) {
    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(description, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("v$version" + " · " + stringResource(R.string.skill_store_builtin_tag), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary)
            }
            Column(horizontalAlignment = Alignment.End) {
                Switch(checked = enabled, onCheckedChange = { onToggle() })
                if (onConfigure != null) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onConfigure, modifier = Modifier.height(28.dp)) {
                        Text(stringResource(R.string.skill_store_configure), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillStoreCard(
    entry: SkillIndexEntry,
    isInstalled: Boolean,
    isInstalling: Boolean,
    onInstall: () -> Unit
) {
    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall)
                Text(entry.description, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("v${entry.version}", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary)
            }
            if (isInstalled) {
                Text(stringResource(R.string.skill_store_installed), color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium)
            } else if (isInstalling) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp))
            } else {
                TextButton(onClick = onInstall) { Text(stringResource(R.string.skill_store_install)) }
            }
        }
    }
}

@Composable
private fun InstalledSkillCard(
    skill: SkillManifest,
    onToggle: () -> Unit,
    onReview: () -> Unit,
    onRemove: () -> Unit
) {
    PaiCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(skill.name, style = MaterialTheme.typography.titleSmall,
                    color = if (skill.enabled) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant)
                Text(skill.description, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (skill.triggers.isNotEmpty()) {
                    Text(
                        text = "Триггеры: " + skill.triggers.joinToString(", ") { "«" + it + "»" },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }
            TextButton(onClick = onReview) {
                Text(stringResource(R.string.skill_store_code), style = MaterialTheme.typography.labelSmall)
            }
            Switch(checked = skill.enabled, onCheckedChange = { onToggle() })
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete),
                    tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun SkillReviewDialog(
    skill: SkillManifest,
    code: String?,
    busy: Boolean,
    error: String?,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Text(stringResource(R.string.skill_store_review_title) + ": " + skill.name)
        },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(skill.description, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.skill_store_sha256) + ": " +
                        skill.sha256.ifBlank { "—" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    stringResource(R.string.skill_store_signature) + ": " +
                        stringResource(
                            if (skill.signature.isNotBlank()) {
                                R.string.skill_store_signature_present
                            } else {
                                R.string.skill_store_signature_missing
                            }
                        ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (skill.capabilities.isNotEmpty()) {
                    Text(
                        stringResource(R.string.skill_store_capabilities) + ": " +
                            skill.capabilities.joinToString(", "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                Text(
                    stringResource(R.string.skill_store_tests_count, skill.tests.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                skill.tests.take(3).forEach { test ->
                    Text(
                        "• ${test.input.take(60)} → ${test.expectedContains.take(60)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (skill.tests.isEmpty()) {
                    Text(
                        stringResource(R.string.skill_store_no_tests_warning),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
                if (skill.signature.isBlank()) {
                    Text(
                        stringResource(R.string.skill_store_unsigned_warning),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.skill_store_review_hint),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                SelectionContainer {
                    Text(
                        text = code ?: stringResource(R.string.skill_store_code_unavailable),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    )
                }
                if (error != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            if (skill.enabled) {
                TextButton(onClick = onDisable, enabled = !busy) {
                    Text(stringResource(R.string.skill_store_disable))
                }
            } else {
                TextButton(onClick = onEnable, enabled = !busy) {
                    Text(
                        if (busy) {
                            stringResource(R.string.skill_store_enabling)
                        } else {
                            stringResource(R.string.skill_store_enable_after_review)
                        }
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.skill_store_close))
            }
        }
    )
}

@Composable
private fun EmailAccountsDialog(
    emailSkill: com.pai.android.agent.skills.EmailSkill,
    onDismiss: () -> Unit
) {
    var accounts by remember { mutableStateOf(emailSkill.listAccounts()) }
    var showAdd by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<com.pai.android.agent.skills.EmailAccount?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.skill_store_email_accounts_title)) },
        text = {
            Column {
                if (accounts.isEmpty()) {
                    Text(stringResource(R.string.skill_store_email_no_accounts))
                } else {
                    accounts.forEach { acc ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(acc.displayName, style = MaterialTheme.typography.bodyMedium)
                                Text(acc.username, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { editingAccount = acc }) {
                                Icon(Icons.Default.Create, stringResource(R.string.skill_store_email_add_account), tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = {
                                emailSkill.removeAccount(acc.id)
                                accounts = emailSkill.listAccounts()
                            }) {
                                Icon(Icons.Default.Delete, "", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { showAdd = true }) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.skill_store_email_add_account))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.skill_store_email_done)) } }
    )

    if (editingAccount != null) {
        val editAcc = editingAccount!!
        var editName by remember(editAcc) { mutableStateOf(editAcc.displayName) }
        var editEmail by remember(editAcc) { mutableStateOf(editAcc.username) }
        var editPass by remember(editAcc) { mutableStateOf(editAcc.password) }
        var showPwdEdit by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { editingAccount = null },
            title = { Text(stringResource(R.string.skill_store_email_edit_title)) },
            text = {
                Column {
                    OutlinedTextField(value = editName, onValueChange = { editName = it },
                        label = { Text(stringResource(R.string.skill_store_email_name_label)) }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(value = editEmail, onValueChange = { editEmail = it },
                        label = { Text(stringResource(R.string.skill_store_email_label)) }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(value = editPass, onValueChange = { editPass = it },
                        label = { Text(stringResource(R.string.skill_store_email_app_password)) },
                        visualTransformation = if (showPwdEdit) VisualTransformation.None
                            else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            IconButton(onClick = { showPwdEdit = !showPwdEdit }) {
                                Icon(if (showPwdEdit) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                            }
                        })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val updated = editAcc.copy(
                        displayName = editName.ifBlank { editEmail },
                        username = editEmail,
                        password = editPass
                    )
                    emailSkill.addAccount(updated)
                    accounts = emailSkill.listAccounts()
                    editingAccount = null
                }, enabled = editEmail.isNotBlank() && editPass.isNotBlank()) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingAccount = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showAdd) {
        var displayName by remember { mutableStateOf("") }
        var email by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var showPwd by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text(stringResource(R.string.skill_store_email_new_title)) },
            text = {
                Column {
                    OutlinedTextField(value = displayName, onValueChange = { displayName = it },
                        label = { Text(stringResource(R.string.skill_store_email_name_label)) }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(value = email, onValueChange = { email = it },
                        label = { Text(stringResource(R.string.skill_store_email_label)) }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(value = password, onValueChange = { password = it },
                        label = { Text(stringResource(R.string.skill_store_email_app_password)) },
                        visualTransformation = if (showPwd) VisualTransformation.None
                            else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            IconButton(onClick = { showPwd = !showPwd }) {
                                Icon(if (showPwd) Icons.Default.VisibilityOff else Icons.Default.Visibility, null)
                            }
                        })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val acc = com.pai.android.agent.skills.EmailAccount(
                        id = email.substringBefore("@"),
                        displayName = displayName.ifBlank { email },
                        imapServer = "imap.mail.ru",
                        smtpServer = "smtp.mail.ru",
                        username = email,
                        password = password
                    )
                    emailSkill.addAccount(acc)
                    accounts = emailSkill.listAccounts()
                    showAdd = false
                }, enabled = email.isNotBlank() && password.isNotBlank()) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface SkillStoreEntryPoint {
    val externalSkillRepository: ExternalSkillRepository
    val pythonScratchSkill: com.pai.android.agent.skills.PythonScratchSkill
    val pythonSkill: com.pai.android.agent.skills.PythonSkill
    val mcpServerController: com.pai.android.agent.mcp.McpServerController
    val memoryRepository: com.pai.android.data.repository.MemoryRepository
}
