package com.cnnew.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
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
    SQLiteOpenHelper(context, "cnnew.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE people(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, phone TEXT DEFAULT '', type TEXT NOT NULL DEFAULT 'Supplier')")
        db.execSQL("CREATE TABLE bills(id INTEGER PRIMARY KEY AUTOINCREMENT, person TEXT NOT NULL, details TEXT, amount REAL NOT NULL, date TEXT DEFAULT CURRENT_TIMESTAMP)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE people ADD COLUMN type TEXT NOT NULL DEFAULT 'Supplier'")
        }
    }
    fun addPerson(name: String, phone: String, type: String) {
        writableDatabase.insert("people", null, ContentValues().apply {
            put("name", name); put("phone", phone); put("type", type)
        })
    }
    fun peopleWithType(): List<String> {
        val result = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT name, phone, type FROM people ORDER BY name", null).use { c ->
            while (c.moveToNext()) {
                val phone = c.getString(1) ?: ""
                result.add("${c.getString(0)} • ${c.getString(2)}" + if (phone.isNotBlank()) " • $phone" else "")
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
            "Records are stored locally on this phone"
        )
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
    val title = if (tamil) "C.N NEW" else "C.N NEW"
    MaterialTheme {
        Scaffold(
            topBar = { TopAppBar(title = { Text(title) }, actions = {
                TextButton(onClick = { tamil = !tamil }) { Text(if (tamil) "தமிழ்" else "EN") }
            }) },
            bottomBar = {
                NavigationBar {
                    listOf("Home", "People", "Billing", "Ledger", "Reports").forEach { item ->
                        NavigationBarItem(
                            selected = page == item,
                            onClick = { page = item },
                            icon = {
                                Icon(when (item) {
                                    "People" -> Icons.Default.People
                                    "Billing" -> Icons.Default.ReceiptLong
                                    "Ledger" -> Icons.Default.AccountBalance
                                    "Reports" -> Icons.Default.BarChart
                                    else -> Icons.Default.Home
                                }, contentDescription = item)
                            },
                            label = { Text(when (item) {
                                "Home" -> if (tamil) "முகப்பு" else "Home"
                                "People" -> if (tamil) "நபர்கள்" else "People"
                                "Billing" -> if (tamil) "பில்லிங்" else "Billing"
                                "Ledger" -> if (tamil) "கணக்கு" else "Ledger"
                                else -> if (tamil) "அறிக்கை" else "Reports"
                            }) }
                        )
                    }
                }
            }
        ) { padding ->
            when (page) {
                "People" -> PeoplePage(tamil, peopleDisplay, onAdd = { name, phone, type ->
                    db.addPerson(name, phone, type); people = db.people(); peopleDisplay = db.peopleWithType()
                }, Modifier.padding(padding))
                "Billing" -> BillingPage(tamil, people, bills, onSave = { person, details, amount ->
                    db.addBill(person, details, amount); bills = db.bills()
                }, Modifier.padding(padding))
                "Ledger" -> SimpleListPage(if (tamil) "கணக்கு" else "Ledger", db.ledger(), Modifier.padding(padding))
                "Reports" -> SimpleListPage(if (tamil) "அறிக்கைகள்" else "Reports", db.reportTotals(), Modifier.padding(padding))
                else -> HomePage(tamil, people.size, bills.size, Modifier.padding(padding))
            }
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
private fun PeoplePage(tamil: Boolean, people: List<String>, onAdd: (String, String, String) -> Unit, modifier: Modifier = Modifier) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("Supplier") }
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (tamil) "நபர் பதிவு" else "Add person", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(name, { name = it }, label = { Text(if (tamil) "பெயர்" else "Name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(phone, { phone = it }, label = { Text(if (tamil) "தொலைபேசி" else "Phone") }, modifier = Modifier.fillMaxWidth())
        Text(if (tamil) "வகை / Type" else "Person type", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilterChip(selected = type == "Supplier", onClick = { type = "Supplier" },
                label = { Text(if (tamil) "சப்ளையர்" else "Supplier") })
            FilterChip(selected = type == "Buyer", onClick = { type = "Buyer" },
                label = { Text(if (tamil) "வாங்குபவர்" else "Buyer") })
        }
        Button(onClick = { if (name.isNotBlank()) { onAdd(name.trim(), phone.trim(), type); name = ""; phone = "" } }, modifier = Modifier.fillMaxWidth()) {
            Text(if (tamil) "சேமி" else "Save")
        }
        HorizontalDivider()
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
