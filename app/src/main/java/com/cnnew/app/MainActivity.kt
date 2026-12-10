package com.cnnew.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
import android.net.Uri
import android.database.sqlite.SQLiteDatabase as AndroidSQLiteDatabase
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private class CNDatabase(context: android.content.Context) :
    SQLiteOpenHelper(context, "cnnew.db", null, 5) {
    private val appContext = context
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE people(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, phone TEXT DEFAULT '', type TEXT NOT NULL DEFAULT 'Supplier', code TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE bills(id INTEGER PRIMARY KEY AUTOINCREMENT, person TEXT NOT NULL, details TEXT, amount REAL NOT NULL, date TEXT DEFAULT CURRENT_TIMESTAMP)")
        db.execSQL("CREATE TABLE flower_entries(id INTEGER PRIMARY KEY AUTOINCREMENT, entry_date TEXT NOT NULL, farmer TEXT NOT NULL, flower_no INTEGER NOT NULL, flower_name TEXT NOT NULL, quantity REAL NOT NULL, unit TEXT NOT NULL, rate REAL NOT NULL, total REAL NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE people ADD COLUMN type TEXT NOT NULL DEFAULT 'Supplier'")
        if (oldVersion < 3) db.execSQL("CREATE TABLE IF NOT EXISTS flower_entries(id INTEGER PRIMARY KEY AUTOINCREMENT, entry_date TEXT NOT NULL, farmer TEXT NOT NULL, flower_no INTEGER NOT NULL, flower_name TEXT NOT NULL, quantity REAL NOT NULL, unit TEXT NOT NULL, rate REAL NOT NULL, total REAL NOT NULL)")
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE people ADD COLUMN code TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE people SET code = CASE WHEN type='Buyer' THEN 'B' ELSE 'S' END || printf('%04d', id)")
        }
        if (oldVersion < 5) db.execSQL("ALTER TABLE people ADD COLUMN place TEXT NOT NULL DEFAULT ''")
    }
    fun addPerson(code: String, name: String, phone: String, place: String, type: String): Boolean {
        val cleanCode = code.trim()
        readableDatabase.rawQuery("SELECT COUNT(*) FROM people WHERE UPPER(code)=UPPER(?)", arrayOf(cleanCode)).use { c ->
            if (c.moveToFirst() && c.getInt(0) > 0) return false
        }
        writableDatabase.insertOrThrow("people", null, ContentValues().apply {
            put("name", name); put("phone", phone); put("type", type); put("code", cleanCode); put("place", place)
        })
        return true
    }
    fun accountByCode(code: String): List<String>? {
        readableDatabase.rawQuery("SELECT name, phone, type, code, place FROM people WHERE code=?", arrayOf(code.trim())).use { c ->
            if (c.moveToFirst()) return listOf(c.getString(0), c.getString(1) ?: "", c.getString(2), c.getString(3), c.getString(4) ?: "")
        }
        return null
    }
    fun billsForPerson(name: String): List<String> {
        val rows = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT date, details, amount FROM bills WHERE person=? ORDER BY id DESC", arrayOf(name)).use { c ->
            while(c.moveToNext()) rows.add(c.getString(0) + " • " + (c.getString(1) ?: "") + " • ₹" + "%.2f".format(c.getDouble(2)))
        }
        return rows
    }
    fun balanceForPerson(name: String): Double {
        readableDatabase.rawQuery("SELECT COALESCE(SUM(amount),0) FROM bills WHERE person=?", arrayOf(name)).use { c ->
            return if (c.moveToFirst()) c.getDouble(0) else 0.0
        }
    }
    fun peopleWithType(): List<String> {
                val result = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT name, phone, type, code, place FROM people ORDER BY name", null).use { c ->
            while (c.moveToNext()) {
                val phone = c.getString(1) ?: ""
                val code = c.getString(3) ?: ""
                val displayName = c.getString(0)
                val personType = c.getString(2)
                val place = c.getString(4) ?: ""
                result.add(code + " • " + displayName + " • " + personType + (if (phone.isNotBlank()) " • " + phone else "") + (if (place.isNotBlank()) " • " + place else ""))
            }
        }
        return result
    }
    fun people(): List<String> {
        val result = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT name FROM people ORDER BY name", null).use { c ->
            while (c.moveToNext()) result.add(c.getString(0))
        }
        return result
    }
    fun addFlower(date: String, farmer: String, number: Int, flower: String, quantity: Double, unit: String, rate: Double) {
        writableDatabase.insert("flower_entries", null, ContentValues().apply {
            put("entry_date", date); put("farmer", farmer); put("flower_no", number)
            put("flower_name", flower); put("quantity", quantity); put("unit", unit)
            put("rate", rate); put("total", quantity * rate)
        })
    }
    fun flowerEntries(): List<String> {
        val rows = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT entry_date, farmer, flower_name, quantity, unit, rate, total FROM flower_entries ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) rows.add("${c.getString(0)} • ${c.getString(1)} • ${c.getString(2)} • ${c.getDouble(3)} ${c.getString(4)} × ₹${c.getDouble(5)} = ₹${c.getDouble(6)}")
        }
        return rows
    }
    fun flowerCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM flower_entries", null).use { c -> return if (c.moveToFirst()) c.getInt(0) else 0 }
    }
    fun flowerTotal(): Double {
        readableDatabase.rawQuery("SELECT COALESCE(SUM(total),0) FROM flower_entries", null).use { c -> return if (c.moveToFirst()) c.getDouble(0) else 0.0 }
    }
    fun suppliers(): List<String> {
        val rows = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT name FROM people WHERE type='Supplier' ORDER BY name", null).use { c -> while(c.moveToNext()) rows.add(c.getString(0)) }
        return rows
    }
    fun addBill(person: String, details: String, amount: Double) {
        writableDatabase.insert("bills", null, ContentValues().apply {
            put("person", person); put("details", details); put("amount", amount)
        })
    }
    fun bills(): List<String> {
        val result = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT person, details, amount, date FROM bills ORDER BY id DESC", null).use { c ->
            while (c.moveToNext()) result.add("${c.getString(0)} • ${c.getString(1)} • ₹${c.getDouble(2)}")
        }
        return result
    }
    fun ledger(): List<String> {
        val result = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT person, SUM(amount), COUNT(*) FROM bills GROUP BY person ORDER BY person", null
        ).use { c ->
            while (c.moveToNext()) {
                result.add("${c.getString(0)} • ${c.getInt(2)} entries • Balance: ₹${"%.2f".format(c.getDouble(1))}")
            }
        }
        return result
    }
    fun reportTotals(): List<String> {
        var positive = 0.0
        var negative = 0.0
        var net = 0.0
        var count = 0
        readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(CASE WHEN amount > 0 THEN amount ELSE 0 END),0), " +
                "COALESCE(SUM(CASE WHEN amount < 0 THEN amount ELSE 0 END),0), " +
                "COALESCE(SUM(amount),0), COUNT(*) FROM bills", null
        ).use { c ->
            if (c.moveToFirst()) {
                positive = c.getDouble(0)
                negative = c.getDouble(1)
                net = c.getDouble(2)
                count = c.getInt(3)
            }
        }
        return listOf(
            "Total entries: $count",
            "Positive total: ₹${"%.2f".format(positive)}",
            "Negative total: ₹${"%.2f".format(negative)}",
            "Net total: ₹${"%.2f".format(net)}",
            "Flower entries: ${flowerCount()}",
            "Flower purchase total: ₹${"%.2f".format(flowerTotal())}",
            "Records are stored locally on this phone"
        )
    }
    fun backupTo(uri: Uri) {
        writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { cursor -> while (cursor.moveToNext()) { } }
        close()
        val source = appContext.getDatabasePath("cnnew.db")
        val output = appContext.contentResolver.openOutputStream(uri, "w") ?: throw IllegalStateException("Could not open backup destination")
        output.use { stream -> source.inputStream().use { it.copyTo(stream) } }
    }

    fun restoreFrom(uri: Uri) {
        val temp = File(appContext.cacheDir, "cnnew-restore.db")
        val input = appContext.contentResolver.openInputStream(uri) ?: throw IllegalStateException("Could not open selected backup")
        input.use { stream -> temp.outputStream().use { stream.copyTo(it) } }
        val checkDb = AndroidSQLiteDatabase.openDatabase(temp.absolutePath, null, AndroidSQLiteDatabase.OPEN_READONLY)
        try {
            checkDb.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                if (!cursor.moveToFirst() || cursor.getString(0) != "ok") throw IllegalArgumentException("This backup file is damaged")
            }
            val required = setOf("people", "bills", "flower_entries")
            val found = mutableSetOf<String>()
            checkDb.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { cursor -> while (cursor.moveToNext()) found.add(cursor.getString(0)) }
            if (!found.containsAll(required)) throw IllegalArgumentException("This is not a C.N NEW backup")
        } finally { checkDb.close() }
        close()
        val target = appContext.getDatabasePath("cnnew.db")
        File(target.absolutePath + "-wal").delete()
        File(target.absolutePath + "-shm").delete()
        temp.copyTo(target, overwrite = true)
        temp.delete()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = CNDatabase(this)
        setContent { CNNewApp(db) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CNNewApp(db: CNDatabase) {
    var page by remember { mutableStateOf("Home") }
    var tamil by remember { mutableStateOf(false) }
    var people by remember { mutableStateOf(db.people()) }
    var peopleDisplay by remember { mutableStateOf(db.peopleWithType()) }
    var bills by remember { mutableStateOf(db.bills()) }
    var flowerRows by remember { mutableStateOf(db.flowerEntries()) }
    var backupMessage by remember { mutableStateOf("") }
    var restoreCandidate by remember { mutableStateOf<Uri?>(null) }
    val context = LocalContext.current
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) { uri -> if (uri != null) { val result = runCatching { db.backupTo(uri) }; backupMessage = if (result.isSuccess) "Backup saved." else "Backup failed: " + (result.exceptionOrNull()?.message ?: "Unknown error") } }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> restoreCandidate = uri }
    val title = if (tamil) "C.N NEW" else "C.N NEW"
    MaterialTheme {
        Scaffold(
            topBar = { TopAppBar(title = { Text(title) }, actions = {
                TextButton(onClick = { tamil = !tamil }) { Text(if (tamil) "தமிழ்" else "EN") }
            }) },
            bottomBar = {
                NavigationBar {
                    listOf("Home", "People", "Flower", "Billing", "Account", "Ledger", "Reports", "Backup").forEach { item ->
                        NavigationBarItem(
                            selected = page == item,
                            onClick = { page = item },
                            icon = {
                                Icon(when (item) {
                                    "People" -> Icons.Default.People
                                    "Flower" -> Icons.Default.LocalFlorist
                                    "Billing" -> Icons.Default.ReceiptLong
                                    "Account" -> Icons.Default.ManageSearch
                                    "Ledger" -> Icons.Default.AccountBalance
                                    "Reports" -> Icons.Default.BarChart
                                    "Backup" -> Icons.Default.CloudUpload
                                    else -> Icons.Default.Home
                                }, contentDescription = item)
                            },
                            label = { Text(when (item) {
                                "Home" -> if (tamil) "முகப்பு" else "Home"
                                "People" -> if (tamil) "நபர்கள்" else "People"
                                "Flower" -> if (tamil) "மலர் பதிவு" else "Flower Input"
                                "Billing" -> if (tamil) "பில்லிங்" else "Billing"
                                "Account" -> if (tamil) "கணக்கு தேடல்" else "Account"
                                "Ledger" -> if (tamil) "கணக்கு" else "Ledger"
                                "Reports" -> if (tamil) "அறிக்கை" else "Reports"
                                else -> if (tamil) "காப்புப்பிரதி" else "Backup"
                            }) }
                        )
                    }
                }
            }
        ) { padding ->
            when (page) {
                "People" -> PeoplePage(tamil, peopleDisplay, onAdd = { code, name, phone, place, type ->
                    val saved = db.addPerson(code, name, phone, place, type)
                    if (saved) { people = db.people(); peopleDisplay = db.peopleWithType() }
                    saved
                }, Modifier.padding(padding))
                "Flower" -> FlowerInputPage(tamil, db.suppliers(), flowerRows, onSave = { date, farmer, no, flower, qty, unit, rate ->
                    db.addFlower(date, farmer, no, flower, qty, unit, rate); flowerRows = db.flowerEntries()
                }, Modifier.padding(padding))
                "Billing" -> BillingPage(tamil, people, bills, onSave = { person, details, amount ->
                    db.addBill(person, details, amount); bills = db.bills()
                }, Modifier.padding(padding))
                "Account" -> AccountLookupPage(tamil, db, Modifier.padding(padding))
                "Ledger" -> SimpleListPage(if (tamil) "கணக்கு" else "Ledger", db.ledger(), Modifier.padding(padding))
                "Reports" -> SimpleListPage(if (tamil) "அறிக்கைகள்" else "Reports", db.reportTotals(), Modifier.padding(padding))
                "Backup" -> BackupPage(tamil, backupMessage, { backupLauncher.launch("C-N-NEW-backup.db") }, { restoreLauncher.launch(arrayOf("*/*")) }, Modifier.padding(padding))
                else -> HomePage(tamil, people.size, bills.size, Modifier.padding(padding))
            }
        restoreCandidate?.let { uri ->
            AlertDialog(
                onDismissRequest = { restoreCandidate = null },
                title = { Text(if (tamil) "காப்புப்பிரதியை மீட்டெடுக்கவா?" else "Restore this backup?") },
                text = { Text(if (tamil) "தற்போதைய பதிவுகள் மாற்றப்படும்." else "This will replace the records currently stored on this phone.") },
                confirmButton = { TextButton(onClick = {
                    val result = runCatching { db.restoreFrom(uri) }
                    backupMessage = if (result.isSuccess) "Backup restored successfully." else "Restore failed: " + (result.exceptionOrNull()?.message ?: "Unknown error")
                    restoreCandidate = null
                    if (result.isSuccess) (context as? ComponentActivity)?.recreate()
                }) { Text(if (tamil) "மீட்டமை" else "Restore") } },
                dismissButton = { TextButton(onClick = { restoreCandidate = null }) { Text(if (tamil) "ரத்து" else "Cancel") } }
            )
        }
        }
    }
}



@Composable
private fun BackupPage(tamil: Boolean, message: String, onBackup: () -> Unit, onRestore: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (tamil) "Google Drive காப்புப்பிரதி" else "Google Drive Backup", style = MaterialTheme.typography.titleLarge)
        Text(if (tamil) "Google Drive திறந்ததும் உங்கள் Gmail கணக்கைத் தேர்ந்தெடுக்கவும். தேவையெனில் முதலில் Google கணக்கில் Sign in செய்யவும்." else "When Google Drive opens, choose your Gmail/Google account. If asked, sign in to Google there first. C.N NEW will not ask for or store your Gmail password.")
        Text(if (tamil) "Backup செய்வது: 1. கீழே உள்ள Backup பொத்தானை அழுத்தவும். 2. Google Drive-ஐத் தேர்ந்தெடுக்கவும். 3. சரியான Gmail கணக்கைத் தேர்ந்தெடுக்கவும். 4. கோப்பைச் சேமிக்கவும்." else "BACKUP STEPS\n1. Tap Back up to Google Drive.\n2. Choose Google Drive in the save screen.\n3. Select the correct Google account if prompted.\n4. Choose a folder and tap Save.")
        Button(onClick = onBackup, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.CloudUpload, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (tamil) "Google Drive-ல் Backup சேமி" else "Back up to Google Drive")
        }
        OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.CloudDownload, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (tamil) "Backup-ஐ Restore செய்" else "Restore from backup")
        }
        Text(if (tamil) "Restore: Drive-ல் உள்ள backup .db கோப்பைத் தேர்ந்தெடுக்கவும். உறுதிப்படுத்திய பிறகு இந்த போனில் உள்ள பதிவுகள் backup பதிவுகளால் மாற்றப்படும். App password அமைப்பை பின்னர் சேர்க்கலாம்." else "RESTORE STEPS\nChoose your saved C.N NEW .db backup from Google Drive. Confirm only when you want to replace this phone's current records. App-opening password protection can be added later; it is not enabled now.")
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
    }
}

private val flowerNames = listOf("Malli", "Mullai", "Jaathi Malli", "Kanakambaram", "Rose", "Arali", "Samanthi", "Sampangi", "Vadamalli", "Kozhi Kondai", "Marikozhundhu", "Thulasi", "Lotus", "Panneer Rose", "Sevvanthi")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlowerInputPage(tamil: Boolean, farmers: List<String>, entries: List<String>,
    onSave: (String, String, Int, String, Double, String, Double) -> Unit, modifier: Modifier = Modifier) {
    var date by remember { mutableStateOf(java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())) }
    var farmer by remember { mutableStateOf("") }
    var farmerExpanded by remember { mutableStateOf(false) }
    var flowerNo by remember { mutableIntStateOf(1) }
    var quantity by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("kg") }
    var rate by remember { mutableStateOf("") }
    val qty = quantity.toDoubleOrNull() ?: 0.0
    val price = rate.toDoubleOrNull() ?: 0.0
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(if (tamil) "மலர் வரவு பதிவு" else "Flower Input", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(date, { date = it }, label = { Text(if (tamil) "தேதி (YYYY-MM-DD)" else "Date (YYYY-MM-DD)") }, modifier = Modifier.fillMaxWidth())
        if (farmers.isNotEmpty()) {
            ExposedDropdownMenuBox(expanded = farmerExpanded, onExpandedChange = { farmerExpanded = !farmerExpanded }) {
                OutlinedTextField(farmer, { farmer = it }, readOnly = true, label = { Text(if (tamil) "விவசாயி / Supplier" else "Farmer / Supplier") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(farmerExpanded) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                ExposedDropdownMenu(expanded = farmerExpanded, onDismissRequest = { farmerExpanded = false }) {
                    farmers.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { farmer = item; farmerExpanded = false }) }
                }
            }
        } else OutlinedTextField(farmer, { farmer = it }, label = { Text(if (tamil) "விவசாயி பெயர்" else "Farmer name (add Supplier in People)") }, modifier = Modifier.fillMaxWidth())
        Text(if (tamil) "மலர் வகை" else "Flower variety")
        var flowerExpanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded = flowerExpanded, onExpandedChange = { flowerExpanded = !flowerExpanded }) {
            OutlinedTextField("${flowerNo}. ${flowerNames[flowerNo-1]}", {}, readOnly = true,
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(flowerExpanded) }, modifier = Modifier.menuAnchor().fillMaxWidth())
            ExposedDropdownMenu(expanded = flowerExpanded, onDismissRequest = { flowerExpanded = false }) {
                flowerNames.forEachIndexed { index, name -> DropdownMenuItem(text = { Text("${index+1}. $name") }, onClick = { flowerNo = index+1; flowerExpanded = false }) }
            }
        }
        OutlinedTextField(quantity, { quantity = it }, label = { Text(if (tamil) "அளவு" else "Quantity") }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = unit == "kg", onClick = { unit = "kg" }, label = { Text("Kg") })
            FilterChip(selected = unit == "gram", onClick = { unit = "gram" }, label = { Text(if (tamil) "கிராம்" else "Gram") })
        }
        OutlinedTextField(rate, { rate = it }, label = { Text(if (tamil) "ஒரு அலகு விலை (₹)" else "Rate per $unit (₹)") }, modifier = Modifier.fillMaxWidth())
        ElevatedCard(Modifier.fillMaxWidth()) { Text((if (tamil) "மொத்தம்: ₹" else "Total: ₹") + "%.2f".format(qty * price), Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge) }
        Button(onClick = {
            if (farmer.isNotBlank() && date.isNotBlank() && qty > 0 && price >= 0) {
                onSave(date.trim(), farmer.trim(), flowerNo, flowerNames[flowerNo-1], qty, unit, price)
                quantity = ""; rate = ""
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (tamil) "மலர் பதிவை சேமி" else "Save flower entry") }
        HorizontalDivider()
        Text(if (tamil) "சமீபத்திய மலர் பதிவுகள்" else "Recent flower entries", style = MaterialTheme.typography.titleMedium)
        LazyColumn { items(entries) { Text(it, Modifier.fillMaxWidth().padding(vertical = 8.dp)) } }
    }
}

@Composable
private fun AccountLookupPage(tamil: Boolean, db: CNDatabase, modifier: Modifier = Modifier) {
    var code by remember { mutableStateOf("") }
    var account by remember { mutableStateOf<List<String>?>(null) }
    var history by remember { mutableStateOf<List<String>>(emptyList()) }
    var balance by remember { mutableDoubleStateOf(0.0) }
    var details by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (tamil) "சப்ளையர் / வாங்குபவர் கணக்கு" else "Supplier / Buyer Account", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(code, { value ->
            code = value
            account = db.accountByCode(value)?.also { found -> history = db.billsForPerson(found[0]); balance = db.balanceForPerson(found[0]) }
        }, label = { Text(if (tamil) "குறியீட்டு எண்" else "Enter code number (1, 2, 3...)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Button(onClick = {
            account = db.accountByCode(code)
            account?.let { history = db.billsForPerson(it[0]); balance = db.balanceForPerson(it[0]); message = "" }
                ?: run { history = emptyList(); message = if (tamil) "இந்த குறியீடு கிடைக்கவில்லை" else "Code not found" }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (tamil) "தேடு" else "Find account") }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
        account?.let { person ->
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(person[0], style = MaterialTheme.typography.titleLarge)
                    Text("Code: " + person[3] + " • " + person[2])
                    Text("Phone: " + person[1].ifBlank { "-" })
                    Text("Place: " + person[4].ifBlank { "-" })
                    Text((if (tamil) "இருப்பு: ₹" else "Balance: ₹") + "%.2f".format(balance), style = MaterialTheme.typography.titleMedium)
                }
            }
            Text(if (tamil) "புதிய வர்த்தகம் / பதிவு" else "Add trade / entry", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(details, { details = it }, label = { Text(if (tamil) "விவரம்" else "Trade details") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(amount, { amount = it }, label = { Text(if (tamil) "தொகை (+ / -)" else "Amount (+ / -)") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                val value = amount.toDoubleOrNull()
                if (value != null && details.isNotBlank()) {
                    db.addBill(person[0], details.trim(), value)
                    history = db.billsForPerson(person[0]); balance = db.balanceForPerson(person[0])
                    details = ""; amount = ""
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (tamil) "பதிவை சேமி" else "Save trade") }
            HorizontalDivider()
            Text(if (tamil) "பில் / பரிவர்த்தனை வரலாறு" else "Bills / transaction history", style = MaterialTheme.typography.titleMedium)
            if (history.isEmpty()) Text(if (tamil) "பதிவுகள் இல்லை" else "No transactions yet")
            LazyColumn { items(history) { Text(it, Modifier.fillMaxWidth().padding(vertical = 8.dp)) } }
        }
    }
}

@Composable
private fun HomePage(tamil: Boolean, people: Int, bills: Int, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (tamil) "கமிஷன் நோட்டு" else "Commission Note Book", style = MaterialTheme.typography.headlineSmall)
        Text(if (tamil) "வணக்கம்" else "Welcome", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ElevatedCard(Modifier.weight(1f)) { Column(Modifier.padding(16.dp)) {
                Text(if (tamil) "நபர்கள்" else "People"); Text("$people", style = MaterialTheme.typography.headlineMedium)
            } }
            ElevatedCard(Modifier.weight(1f)) { Column(Modifier.padding(16.dp)) {
                Text(if (tamil) "பதிவுகள்" else "Entries"); Text("$bills", style = MaterialTheme.typography.headlineMedium)
            } }
        }
        Text(if (tamil) "கீழே உள்ள பட்டியலில் இருந்து ஒரு பகுதியைத் தேர்ந்தெடுக்கவும்." else "Choose a section from the bottom navigation.")
        Text(if (tamil) "குறிப்பு: இது ஆரம்ப கட்டம். அசல் செயலியின் கணக்கீட்டு விதிகள் அடுத்த கட்டத்தில் சேர்க்கப்படும்." else "Foundation build: original app calculations and detailed screens are still to be implemented.")
    }
}

@Composable
private fun PeoplePage(tamil: Boolean, people: List<String>, onAdd: (String, String, String, String, String) -> Boolean, modifier: Modifier = Modifier) {
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("Supplier") }
    var message by remember { mutableStateOf("") }
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (tamil) "நபர் பதிவு" else "Add person", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(code, { code = it.filter { ch -> ch.isDigit() } }, label = { Text(if (tamil) "குறியீட்டு எண்" else "Code number (1, 2, 3...)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(name, { name = it }, label = { Text(if (tamil) "பெயர்" else "Name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(phone, { phone = it }, label = { Text(if (tamil) "தொலைபேசி" else "Phone number") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(place, { place = it }, label = { Text(if (tamil) "ஊர் / இடம்" else "Place") }, modifier = Modifier.fillMaxWidth())
        Text(if (tamil) "வகை / Type" else "Person type", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterChip(selected = type == "Supplier", onClick = { type = "Supplier" },
                label = { Text(if (tamil) "சப்ளையர்" else "Supplier") })
            FilterChip(selected = type == "Buyer", onClick = { type = "Buyer" },
                label = { Text(if (tamil) "வாங்குபவர்" else "Buyer") })
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
        Button(onClick = {
            if (name.isBlank() || code.isBlank()) {
                message = if (tamil) "பெயர் மற்றும் குறியீட்டு எண்ணை உள்ளிடவும்" else "Enter both name and your chosen code."
            } else if (onAdd(code.trim(), name.trim(), phone.trim(), place.trim(), type)) {
                name = ""; phone = ""; place = ""; code = ""; message = ""
            } else {
                message = if (tamil) "இந்த குறியீட்டு எண் ஏற்கனவே உள்ளது" else "That code is already in use. Enter a different code."
            }
        }, modifier = Modifier.fillMaxWidth()) {
            Text(if (tamil) "சேமி" else "Save")
        }
        HorizontalDivider()
        Text(if (tamil) "நபர்கள் மற்றும் குறியீடுகள்" else "People and their codes", style = MaterialTheme.typography.titleMedium)
        LazyColumn { items(people) { Text(it, Modifier.fillMaxWidth().padding(12.dp)) } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BillingPage(tamil: Boolean, people: List<String>, bills: List<String>, onSave: (String, String, Double) -> Unit, modifier: Modifier = Modifier) {
    var person by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (tamil) "புதிய பில்" else "New entry", style = MaterialTheme.typography.titleLarge)
        if (people.isNotEmpty()) {
            var expanded by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                OutlinedTextField(value = person, onValueChange = { person = it }, readOnly = false,
                    label = { Text(if (tamil) "பெயர்" else "Person") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.menuAnchor().fillMaxWidth())
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    people.forEach { p -> DropdownMenuItem(text = { Text(p) }, onClick = { person = p; expanded = false }) }
                }
            }
        } else OutlinedTextField(person, { person = it }, label = { Text(if (tamil) "பெயர்" else "Person") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(details, { details = it }, label = { Text(if (tamil) "விவரம்" else "Details") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(amount, { amount = it }, label = { Text(if (tamil) "தொகை (+ / -)" else "Amount (+ / -)") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = {
            val value = amount.toDoubleOrNull()
            if (person.isNotBlank() && value != null) { onSave(person.trim(), details.trim(), value); details = ""; amount = "" }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (tamil) "சேமி" else "Save entry") }
        HorizontalDivider()
        Text(if (tamil) "சமீபத்திய பதிவுகள்" else "Recent entries")
        LazyColumn { items(bills) { Text(it, Modifier.fillMaxWidth().padding(10.dp)) } }
    }
}

@Composable
private fun SimpleListPage(title: String, rows: List<String>, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(16.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        LazyColumn { items(rows) { Text(it, Modifier.fillMaxWidth().padding(12.dp)) } }
    }
}
