package com.cnnew.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
import android.net.Uri
import android.content.Context
import androidx.documentfile.provider.DocumentFile
import androidx.work.*
import java.util.concurrent.TimeUnit
import android.database.sqlite.SQLiteDatabase as AndroidSQLiteDatabase
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private data class TradeRow(val id:Long,val tradeNo:String,val date:String,val supplier:String,val flower:String,val weight:Double,val unit:String,val price:Double,val total:Double,val arrears:Double,val notes:String,val sold:Double,val unsold:Double)

private class CNDatabase(context: android.content.Context) :
    SQLiteOpenHelper(context, "cnnew.db", null, 8) {
    private val appContext = context
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE people(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, phone TEXT DEFAULT '', type TEXT NOT NULL DEFAULT 'Supplier', code TEXT NOT NULL DEFAULT '', place TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE bills(id INTEGER PRIMARY KEY AUTOINCREMENT, person TEXT NOT NULL, details TEXT, amount REAL NOT NULL, date TEXT DEFAULT CURRENT_TIMESTAMP)")
        db.execSQL("CREATE TABLE flower_entries(id INTEGER PRIMARY KEY AUTOINCREMENT, entry_date TEXT NOT NULL, farmer TEXT NOT NULL, flower_no INTEGER NOT NULL, flower_name TEXT NOT NULL, quantity REAL NOT NULL, unit TEXT NOT NULL, rate REAL NOT NULL, total REAL NOT NULL)")
        createTradeTables(db)
        createTradeUndoTables(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE people ADD COLUMN type TEXT NOT NULL DEFAULT 'Supplier'")
        if (oldVersion < 3) db.execSQL("CREATE TABLE IF NOT EXISTS flower_entries(id INTEGER PRIMARY KEY AUTOINCREMENT, entry_date TEXT NOT NULL, farmer TEXT NOT NULL, flower_no INTEGER NOT NULL, flower_name TEXT NOT NULL, quantity REAL NOT NULL, unit TEXT NOT NULL, rate REAL NOT NULL, total REAL NOT NULL)")
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE people ADD COLUMN code TEXT NOT NULL DEFAULT ''")
            db.execSQL("UPDATE people SET code = CASE WHEN type='Buyer' THEN 'B' ELSE 'S' END || printf('%04d', id)")
        }
        if (oldVersion < 5 && !hasColumn(db, "people", "place")) db.execSQL("ALTER TABLE people ADD COLUMN place TEXT NOT NULL DEFAULT ''")
        if (oldVersion == 5 && !hasColumn(db, "people", "place")) db.execSQL("ALTER TABLE people ADD COLUMN place TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 7) createTradeTables(db)
        if (oldVersion < 8) createTradeUndoTables(db)
    }
    private fun createTradeTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS supplier_trades(id INTEGER PRIMARY KEY AUTOINCREMENT, trade_no TEXT NOT NULL UNIQUE, trade_date TEXT NOT NULL, supplier TEXT NOT NULL, flower_name TEXT NOT NULL, weight REAL NOT NULL, unit TEXT NOT NULL, price REAL NOT NULL, total REAL NOT NULL, arrears REAL NOT NULL, notes TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS buyer_trades(id INTEGER PRIMARY KEY AUTOINCREMENT, trade_no TEXT NOT NULL UNIQUE, supplier_trade_id INTEGER NOT NULL, trade_date TEXT NOT NULL, buyer TEXT NOT NULL, weight REAL NOT NULL, price REAL NOT NULL, total REAL NOT NULL, arrears REAL NOT NULL, notes TEXT NOT NULL)")
    }
    private fun createTradeUndoTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS undo_supplier_trades AS SELECT * FROM supplier_trades WHERE 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS undo_buyer_trades AS SELECT * FROM buyer_trades WHERE 0")
        db.execSQL("CREATE TABLE IF NOT EXISTS undo_trade_meta(id INTEGER PRIMARY KEY CHECK(id=1), kind TEXT NOT NULL)")
    }
    fun hasUndoTrade(): Boolean {
        return readableDatabase.rawQuery("SELECT COUNT(*) FROM undo_trade_meta WHERE id=1", null).use { c -> c.moveToFirst() && c.getInt(0)>0 }
    }
    fun deleteSupplierTrade(id: Long): Boolean {
        val db=writableDatabase
        db.beginTransaction()
        try {
            createTradeUndoTables(db)
            db.delete("undo_supplier_trades",null,null); db.delete("undo_buyer_trades",null,null)
            db.execSQL("INSERT INTO undo_supplier_trades SELECT * FROM supplier_trades WHERE id=?",arrayOf(id))
            db.execSQL("INSERT INTO undo_buyer_trades SELECT * FROM buyer_trades WHERE supplier_trade_id=?",arrayOf(id))
            val ok=db.delete("supplier_trades","id=?",arrayOf(id.toString()))>0
            if(!ok) return false
            db.delete("buyer_trades","supplier_trade_id=?",arrayOf(id.toString()))
            db.insertWithOnConflict("undo_trade_meta",null,ContentValues().apply { put("id",1); put("kind","supplier") },SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
            AutoBackup.request(appContext)
            return true
        } finally { db.endTransaction() }
    }
    fun deleteBuyerTrade(tradeNo: String): Boolean {
        val db=writableDatabase
        db.beginTransaction()
        try {
            createTradeUndoTables(db)
            db.delete("undo_supplier_trades",null,null); db.delete("undo_buyer_trades",null,null)
            db.execSQL("INSERT INTO undo_buyer_trades SELECT * FROM buyer_trades WHERE trade_no=?",arrayOf(tradeNo))
            val ok=db.delete("buyer_trades","trade_no=?",arrayOf(tradeNo))>0
            if(!ok) return false
            db.insertWithOnConflict("undo_trade_meta",null,ContentValues().apply { put("id",1); put("kind","buyer") },SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
            AutoBackup.request(appContext)
            return true
        } finally { db.endTransaction() }
    }
    fun undoDeleteTrade(): Boolean {
        val db=writableDatabase
        db.beginTransaction()
        try {
            var kind=""
            db.rawQuery("SELECT kind FROM undo_trade_meta WHERE id=1",null).use { c -> if(!c.moveToFirst()) return false else kind=c.getString(0) }
            if(kind=="supplier") {
                db.execSQL("INSERT OR REPLACE INTO supplier_trades SELECT * FROM undo_supplier_trades")
                db.execSQL("INSERT OR REPLACE INTO buyer_trades SELECT * FROM undo_buyer_trades")
            } else if(kind=="buyer") {
                db.execSQL("INSERT OR REPLACE INTO buyer_trades SELECT * FROM undo_buyer_trades")
            } else return false
            db.delete("undo_supplier_trades",null,null); db.delete("undo_buyer_trades",null,null); db.delete("undo_trade_meta",null,null)
            db.setTransactionSuccessful()
            AutoBackup.request(appContext)
            return true
        } finally { db.endTransaction() }
    }
    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) if (nameIndex >= 0 && cursor.getString(nameIndex) == column) return true
        }
        return false
    }
    fun deletePerson(code: String): Boolean {
        val db = writableDatabase
        db.execSQL("CREATE TABLE IF NOT EXISTS undo_people AS SELECT * FROM people WHERE 0")
        db.delete("undo_people", null, null)
        db.execSQL("INSERT INTO undo_people SELECT * FROM people WHERE code=?", arrayOf(code))
        val deleted = db.delete("people", "code=?", arrayOf(code)) > 0
        if (deleted) AutoBackup.request(appContext)
        return deleted
    }
    fun undoDeletePerson(): Boolean {
        val db = writableDatabase
        val has = db.rawQuery("SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='undo_people'", null).use { c -> c.moveToFirst() && c.getInt(0)>0 }
        if (!has) return false
        val row = db.rawQuery("SELECT COUNT(*) FROM undo_people", null).use { c -> c.moveToFirst() && c.getInt(0)>0 }
        if (!row) return false
        db.execSQL("INSERT OR REPLACE INTO people SELECT * FROM undo_people")
        db.delete("undo_people", null, null)
        AutoBackup.request(appContext)
        return true
    }
    fun hasUndoPerson(): Boolean {
        val has = readableDatabase.rawQuery("SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='undo_people'", null).use { c -> c.moveToFirst() && c.getInt(0)>0 }
        return has && readableDatabase.rawQuery("SELECT COUNT(*) FROM undo_people", null).use { c -> c.moveToFirst() && c.getInt(0)>0 }
    }
    fun updatePerson(oldCode: String, code: String, name: String, phone: String, place: String, type: String): Boolean {
        val cleanOldCode = oldCode.trim()
        val cleanCode = code.trim()
        val cleanName = name.trim()
        if (cleanOldCode.isBlank() || cleanCode.isBlank() || cleanName.isBlank()) return false
        val db = writableDatabase
        db.beginTransaction()
        var saved = false
        try {
            val personId = db.rawQuery(
                "SELECT id FROM people WHERE TRIM(code)=? COLLATE NOCASE LIMIT 1",
                arrayOf(cleanOldCode)
            ).use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: return false

            val duplicate = db.rawQuery(
                "SELECT COUNT(*) FROM people WHERE TRIM(code)=? COLLATE NOCASE AND id<>?",
                arrayOf(cleanCode, personId.toString())
            ).use { c -> c.moveToFirst() && c.getInt(0) > 0 }
            if (duplicate) return false

            val values = ContentValues().apply {
                put("code", cleanCode)
                put("name", cleanName)
                put("phone", phone.trim())
                put("place", place.trim())
                put("type", type)
            }
            saved = db.update("people", values, "id=?", arrayOf(personId.toString())) == 1
            if (saved) db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (saved) AutoBackup.request(appContext)
        return saved
    }
    fun addPerson(code: String, name: String, phone: String, place: String, type: String): Boolean {
        val cleanCode = code.trim()
        readableDatabase.rawQuery("SELECT COUNT(*) FROM people WHERE UPPER(code)=UPPER(?)", arrayOf(cleanCode)).use { c ->
            if (c.moveToFirst() && c.getInt(0) > 0) return false
        }
        writableDatabase.insertOrThrow("people", null, ContentValues().apply {
            put("name", name); put("phone", phone); put("type", type); put("code", cleanCode); put("place", place)
        })
        AutoBackup.request(appContext)
        return true
    }
    fun accountByCode(code: String): List<String>? {
        readableDatabase.rawQuery("SELECT name, phone, type, code, place FROM people WHERE code=?", arrayOf(code.trim())).use { c ->
            if (c.moveToFirst()) return listOf(c.getString(0), c.getString(1) ?: "", c.getString(2), c.getString(3), c.getString(4) ?: "")
        }
        return null
    }
    fun codeByName(name: String, type: String): String {
        readableDatabase.rawQuery("SELECT code FROM people WHERE name=? AND type=? ORDER BY id LIMIT 1", arrayOf(name, type)).use { c ->
            return if (c.moveToFirst()) c.getString(0) ?: "" else ""
        }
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
        AutoBackup.request(appContext)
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
    fun buyers(): List<String> {
        val rows = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT name FROM people WHERE type='Buyer' ORDER BY name", null).use { c -> while(c.moveToNext()) rows.add(c.getString(0)) }
        return rows
    }
    fun tradeRows(): List<TradeRow> {
        val rows=mutableListOf<TradeRow>()
        readableDatabase.rawQuery("SELECT s.id,s.trade_no,s.trade_date,s.supplier,s.flower_name,s.weight,s.unit,s.price,s.total,s.arrears,s.notes,COALESCE((SELECT SUM(b.weight) FROM buyer_trades b WHERE b.supplier_trade_id=s.id),0) FROM supplier_trades s ORDER BY s.id DESC",null).use { c -> while(c.moveToNext()) { val w=c.getDouble(5); val sold=c.getDouble(11); rows.add(TradeRow(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),w,c.getString(6),c.getDouble(7),c.getDouble(8),c.getDouble(9),c.getString(10),sold,(w-sold).coerceAtLeast(0.0))) } }
        return rows
    }
    fun updateSupplierTrade(id:Long,date:String,supplier:String,flower:String,weight:Double,unit:String,price:Double,arrears:Double,notes:String):Boolean {
        if(date.isBlank()||supplier.isBlank()||weight<=0||price<0) return false
        val db=writableDatabase
        val allocated=db.rawQuery("SELECT COALESCE(SUM(weight),0) FROM buyer_trades WHERE supplier_trade_id=?",arrayOf(id.toString())).use { c -> if(c.moveToFirst()) c.getDouble(0) else 0.0 }
        if(weight+0.000001<allocated) return false
        val changed=db.update("supplier_trades",ContentValues().apply {
            put("trade_date",date); put("supplier",supplier); put("flower_name",flower); put("weight",weight)
            put("unit",unit); put("price",price); put("total",kotlin.math.floor(weight*price)); put("arrears",arrears); put("notes",notes)
        },"id=?",arrayOf(id.toString()))>0
        if(changed) AutoBackup.request(appContext)
        return changed
    }
    fun saveSupplierTrade(date:String,supplier:String,flower:String,weight:Double,unit:String,price:Double,arrears:Double,notes:String):Boolean {
        if(date.isBlank()||supplier.isBlank()||weight<=0||price<0) return false
        val n=readableDatabase.rawQuery("SELECT COUNT(*) FROM supplier_trades WHERE trade_date=?",arrayOf(date)).use { c -> if(c.moveToFirst()) c.getInt(0)+1 else 1 }
        writableDatabase.insertOrThrow("supplier_trades",null,ContentValues().apply { put("trade_no",date+"/S"+String.format(java.util.Locale.US,"%03d",n)); put("trade_date",date); put("supplier",supplier); put("flower_name",flower); put("weight",weight); put("unit",unit); put("price",price); put("total",kotlin.math.floor(weight*price)); put("arrears",arrears); put("notes",notes) })
        AutoBackup.request(appContext); return true
    }
    fun saveBuyerTrade(id:Long,buyer:String,weight:Double,price:Double,arrears:Double,notes:String):String? {
        if(buyer.isBlank()||weight<=0||price<0) return "வாங்குபவர், எடை, விலையை சரிபார்க்கவும்"
        val db=writableDatabase; db.beginTransaction()
        try {
            var date=""; var remaining=0.0
            db.rawQuery("SELECT trade_date,weight-COALESCE((SELECT SUM(weight) FROM buyer_trades WHERE supplier_trade_id=?),0) FROM supplier_trades WHERE id=?",arrayOf(id.toString(),id.toString())).use { c -> if(!c.moveToFirst()) return "சப்ளையர் பதிவு இல்லை"; date=c.getString(0); remaining=c.getDouble(1) }
            if(weight>remaining+0.000001) return "வாங்குபவர் எடை மீதமுள்ள எடையை விட அதிகம். மீதி: $remaining"
            val n=db.rawQuery("SELECT COUNT(*) FROM buyer_trades WHERE trade_date=?",arrayOf(date)).use { c -> if(c.moveToFirst()) c.getInt(0)+1 else 1 }
            db.insertOrThrow("buyer_trades",null,ContentValues().apply { put("trade_no",date+"/B"+String.format(java.util.Locale.US,"%03d",n)); put("supplier_trade_id",id); put("trade_date",date); put("buyer",buyer); put("weight",weight); put("price",price); put("total",kotlin.math.ceil(weight*price)); put("arrears",arrears); put("notes",notes) })
            db.setTransactionSuccessful(); AutoBackup.request(appContext); return null
        } catch(e:Exception) { return e.message ?: "சேமிக்க முடியவில்லை" } finally { db.endTransaction() }
    }
    fun addBuyerAndAllocate(id:Long,code:String,name:String,phone:String,place:String,weight:Double,price:Double,arrears:Double,notes:String):String? {
        if(code.isBlank()||weight<=0||price<0) return "Enter buyer code, weight and valid price."
        val db=writableDatabase
        db.beginTransaction()
        try {
            var buyerName=name.trim()
            db.rawQuery("SELECT name,type FROM people WHERE UPPER(code)=UPPER(?)",arrayOf(code.trim())).use { c ->
                if(c.moveToFirst()) {
                    if(c.getString(1)!="Buyer") return "This code belongs to a non-buyer account."
                    buyerName=c.getString(0)
                } else {
                    if(buyerName.isBlank()) return "Enter buyer name."
                    db.insertOrThrow("people",null,ContentValues().apply {
                        put("code",code.trim()); put("name",buyerName); put("phone",phone.trim()); put("place",place.trim()); put("type","Buyer")
                    })
                }
            }
            var date=""; var remaining=0.0
            db.rawQuery("SELECT trade_date,weight-COALESCE((SELECT SUM(weight) FROM buyer_trades WHERE supplier_trade_id=?),0) FROM supplier_trades WHERE id=?",arrayOf(id.toString(),id.toString())).use { c ->
                if(!c.moveToFirst()) return "Supplier trade not found."
                date=c.getString(0); remaining=c.getDouble(1)
            }
            if(weight>remaining+0.000001) return "Weight exceeds unsold balance. Remaining: $remaining"
            val n=db.rawQuery("SELECT COUNT(*) FROM buyer_trades WHERE trade_date=?",arrayOf(date)).use { c -> if(c.moveToFirst()) c.getInt(0)+1 else 1 }
            db.insertOrThrow("buyer_trades",null,ContentValues().apply {
                put("trade_no",date+"/B"+String.format(java.util.Locale.US,"%03d",n)); put("supplier_trade_id",id)
                put("trade_date",date); put("buyer",buyerName); put("weight",weight); put("price",price)
                put("total",kotlin.math.ceil(weight*price)); put("arrears",arrears); put("notes",notes)
            })
            db.setTransactionSuccessful()
            AutoBackup.request(appContext)
            return null
        } catch(e:Exception) { return e.message ?: "Could not add buyer allocation." }
        finally { db.endTransaction() }
    }
    fun buyerEditRows(id:Long):List<List<String>> {
        val out=mutableListOf<List<String>>()
        readableDatabase.rawQuery("SELECT trade_no,buyer,weight,price,arrears,notes FROM buyer_trades WHERE supplier_trade_id=? ORDER BY id",arrayOf(id.toString())).use { c ->
            while(c.moveToNext()) out.add(listOf(c.getString(0),c.getString(1),c.getDouble(2).toString(),c.getDouble(3).toString(),c.getDouble(4).toString(),c.getString(5)))
        }
        return out
    }
    fun buyerRows(id:Long):List<String> { val r=mutableListOf<String>(); readableDatabase.rawQuery("SELECT trade_no,buyer,weight,price,total,arrears,notes FROM buyer_trades WHERE supplier_trade_id=? ORDER BY id",arrayOf(id.toString())).use { c -> while(c.moveToNext()) r.add(c.getString(0)+" • "+c.getString(1)+" • "+c.getDouble(2)+" × ₹"+c.getDouble(3)+" = ₹"+c.getDouble(4)+" • R.Cash ₹"+c.getDouble(5)+" • "+c.getString(6)) }; return r }
    fun updateBuyerTrade(tradeNo:String,buyer:String,weight:Double,price:Double,arrears:Double,notes:String):String? {
        if(buyer.isBlank()||weight<=0||price<0) return "Check buyer, weight and price"
        val db=writableDatabase
        db.rawQuery("SELECT supplier_trade_id FROM buyer_trades WHERE trade_no=?",arrayOf(tradeNo)).use { c ->
            if(!c.moveToFirst()) return "Buyer trade not found"
            val supplierId=c.getLong(0)
            val remaining=db.rawQuery("SELECT weight-COALESCE((SELECT SUM(weight) FROM buyer_trades WHERE supplier_trade_id=? AND trade_no<>?),0) FROM supplier_trades WHERE id=?",arrayOf(supplierId.toString(),tradeNo,supplierId.toString())).use { x -> if(x.moveToFirst()) x.getDouble(0) else 0.0 }
            if(weight>remaining+0.000001) return "Buyer weight exceeds available balance: $remaining"
        }
        val changed=db.update("buyer_trades",ContentValues().apply {
            put("buyer",buyer); put("weight",weight); put("price",price); put("total",kotlin.math.ceil(weight*price)); put("arrears",arrears); put("notes",notes)
        },"trade_no=?",arrayOf(tradeNo))
        if(changed>0) AutoBackup.request(appContext)
        return if(changed>0) null else "Could not update buyer trade"
    }
    fun addBill(person: String, details: String, amount: Double) {
        writableDatabase.insert("bills", null, ContentValues().apply {
            put("person", person); put("details", details); put("amount", amount)
        })
        AutoBackup.request(appContext)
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

private object AutoBackup {
    private const val PREFS = "cnnew_auto_backup"
    private const val FREQ = "frequency"
    private const val DRIVE_TREE = "drive_tree"
    private const val PERIODIC_NAME = "cnnew-periodic-backup"

    fun ensureScheduled(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(FREQ)) setFrequency(context, "change")
        else schedule(context, prefs.getString(FREQ, "change") ?: "change")
    }

    fun frequency(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(FREQ, "change") ?: "change"

    fun hasDriveFolder(context: Context): Boolean =
        !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DRIVE_TREE, null).isNullOrBlank()

    fun setDriveFolder(context: Context, uri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(DRIVE_TREE, uri.toString()).apply()
        request(context, true)
    }

    fun setFrequency(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(FREQ, value).apply()
        schedule(context, value)
        request(context, true)
    }

    private fun schedule(context: Context, value: String) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(PERIODIC_NAME)
        if (value == "daily" || value == "hourly") {
            val hours = if (value == "daily") 24L else 1L
            val work = PeriodicWorkRequestBuilder<AutoBackupWorker>(hours, TimeUnit.HOURS).build()
            wm.enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE, work)
        }
    }

    fun request(context: Context, force: Boolean = false) {
        if (!force && frequency(context) != "change") return
        val work = OneTimeWorkRequestBuilder<AutoBackupWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "cnnew-change-backup", ExistingWorkPolicy.REPLACE, work
        )
    }

    fun perform(context: Context): Boolean {
        val helper = CNDatabase(context)
        try {
            helper.writableDatabase.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { c -> while (c.moveToNext()) { } }
        } finally {
            helper.close()
        }
        val source = context.getDatabasePath("cnnew.db")
        if (!source.exists()) return false
        val localDir = File(context.filesDir, "backups")
        if (!localDir.exists()) localDir.mkdirs()
        File(localDir, "C-N-NEW-latest.db").outputStream().use { out ->
            source.inputStream().use { input -> input.copyTo(out) }
        }

        val treeText = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DRIVE_TREE, null)
        if (treeText.isNullOrBlank()) return true
        val tree = DocumentFile.fromTreeUri(context, Uri.parse(treeText)) ?: return false
        if (!tree.canWrite()) return false
        tree.findFile("C-N-NEW-latest.db")?.delete()
        val target = tree.createFile("application/octet-stream", "C-N-NEW-latest.db") ?: return false
        context.contentResolver.openOutputStream(target.uri, "w")?.use { out ->
            source.inputStream().use { input -> input.copyTo(out) }
        } ?: return false
        return true
    }
}

private class AutoBackupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        if (AutoBackup.perform(applicationContext)) Result.success() else Result.retry()
    } catch (_: Exception) {
        Result.retry()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = CNDatabase(this)
        runCatching { AutoBackup.ensureScheduled(this) }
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
    var backupFrequency by remember { mutableStateOf(AutoBackup.frequency(context)) }
    val driveFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val result = runCatching { AutoBackup.setDriveFolder(context, uri) }
            backupMessage = if (result.isSuccess) "Google Drive folder connected. Automatic backup started." else "Could not connect folder: " + (result.exceptionOrNull()?.message ?: "Unknown error")
        }
    }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) { uri -> if (uri != null) { val result = runCatching { db.backupTo(uri) }; backupMessage = if (result.isSuccess) "Backup saved." else "Backup failed: " + (result.exceptionOrNull()?.message ?: "Unknown error") } }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> restoreCandidate = uri }
    val title = if (tamil) "C.N NEW" else "C.N NEW"
    MaterialTheme {
        Scaffold(
            topBar = { TopAppBar(title = { Text(title) }, actions = {
                TextButton(onClick = { tamil = !tamil }) { Text(if (tamil) "தமிழ்" else "EN") }
            }) },
            bottomBar = {
                NavigationBar(
                    windowInsets = WindowInsets.navigationBars,
                    tonalElevation = 4.dp
                ) {
                    listOf("Home", "People", "Trades", "Billing", "Account", "Ledger", "Reports", "Backup").forEach { item ->
                        NavigationBarItem(
                            selected = page == item,
                            onClick = { page = item },
                            icon = {
                                Icon(when (item) {
                                    "People" -> Icons.Default.People
                                    "Trades" -> Icons.Default.LocalFlorist
                                    "Billing" -> Icons.Default.ReceiptLong
                                    "Account" -> Icons.Default.ManageSearch
                                    "Ledger" -> Icons.Default.AccountBalance
                                    "Reports" -> Icons.Default.BarChart
                                    "Backup" -> Icons.Default.CloudUpload
                                    else -> Icons.Default.Home
                                }, contentDescription = item)
                            },
                            label = {
                                Text(when (item) {
                                    "Home" -> if (tamil) "முகப்பு" else "Home"
                                    "People" -> if (tamil) "நபர்கள்" else "People"
                                    "Trades" -> if (tamil) "வர்த்தகம்" else "Trades"
                                    "Billing" -> if (tamil) "பில்" else "Billing"
                                    "Account" -> if (tamil) "தேடல்" else "Account"
                                    "Ledger" -> if (tamil) "கணக்கு" else "Ledger"
                                    "Reports" -> if (tamil) "அறிக்கை" else "Reports"
                                    else -> if (tamil) "Backup" else "Backup"
                                })
                            }
                        )
                    }
                }
            }
        ) { padding ->
            when (page) {
                "People" -> PeoplePage(tamil, peopleDisplay, db, onAdd = { code, name, phone, place, type ->
                    val saved = db.addPerson(code, name, phone, place, type)
                    if (saved) { people = db.people(); peopleDisplay = db.peopleWithType() }
                    saved
                }, onRefresh = { people = db.people(); peopleDisplay = db.peopleWithType() }, Modifier.padding(padding))
                "Trades" -> TradesManagementPage(tamil, db, Modifier.padding(padding))
                "Billing" -> BillingPage(tamil, people, bills, onSave = { person, details, amount ->
                    db.addBill(person, details, amount); bills = db.bills()
                }, Modifier.padding(padding))
                "Account" -> AccountLookupPage(tamil, db, Modifier.padding(padding))
                "Ledger" -> SimpleListPage(if (tamil) "கணக்கு" else "Ledger", db.ledger(), Modifier.padding(padding))
                "Reports" -> SimpleListPage(if (tamil) "அறிக்கைகள்" else "Reports", db.reportTotals(), Modifier.padding(padding))
                "Backup" -> BackupPage(
                    tamil, backupMessage,
                    { backupLauncher.launch("C-N-NEW-backup.db") },
                    { restoreLauncher.launch(arrayOf("*/*")) },
                    backupFrequency,
                    { value -> backupFrequency = value; AutoBackup.setFrequency(context, value) },
                    { driveFolderLauncher.launch(null) },
                    AutoBackup.hasDriveFolder(context),
                    Modifier.padding(padding)
                )
                else -> HomePage(tamil, people.size, bills.size, onNavigate = { page = it }, Modifier.padding(padding))
            }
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



@Composable
private fun BackupPage(
    tamil: Boolean,
    message: String,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    frequency: String,
    onFrequencyChange: (String) -> Unit,
    onChooseDrive: () -> Unit,
    driveConnected: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (tamil) "தானியங்கி காப்புப்பிரதி" else "Automatic Backup", style = MaterialTheme.typography.titleLarge)
        Text(if (tamil) "காப்புப்பிரதி போனிலும் Google Drive-லும் சேமிக்கப்படும்." else "Backups are saved on this phone and, after you select a Drive folder, in Google Drive too.")
        Text(if (tamil) "Backup இடம்" else "Google Drive folder")
        OutlinedButton(onClick = onChooseDrive, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.FolderOpen, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (driveConnected) (if (tamil) "Drive கோப்புறை மாற்று" else "Change Google Drive folder") else (if (tamil) "Google Drive கோப்புறையைத் தேர்ந்தெடு" else "Choose Google Drive folder"))
        }
        Text(if (driveConnected) (if (tamil) "Google Drive இணைக்கப்பட்டுள்ளது" else "Google Drive folder selected") else (if (tamil) "Drive கோப்புறையை ஒருமுறை தேர்ந்தெடுக்கவும். அதன்பின் தானாக சேமிக்கும்." else "Choose a Google Drive folder once to enable automatic Drive copies."))
        HorizontalDivider()
        Text(if (tamil) "Backup நேரம்" else "Automatic backup frequency", style = MaterialTheme.typography.titleMedium)
        listOf("change" to (if (tamil) "ஒவ்வொரு மாற்றத்திற்கும்" else "Every change"), "hourly" to (if (tamil) "ஒவ்வொரு மணிநேரமும்" else "Every hour"), "daily" to (if (tamil) "தினமும்" else "Every day")).forEach { (key, label) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(selected = frequency == key, onClick = { onFrequencyChange(key) })
                Text(label, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Text(if (tamil) "ஒவ்வொரு மாற்றம்: நபர், மலர் பதிவு அல்லது பரிவர்த்தனை சேமித்ததும் Backup உருவாகும்." else "Every change backs up after a person, flower entry or transaction is saved. Hourly and daily backups run automatically in the background.")
        Text(if (tamil) "குறிப்பு: Drive backup-க்கு இணையம் தேவை. இணையம் இல்லாவிட்டாலும் போன் backup சேமிக்கப்படும்." else "Drive backups need internet access. Phone backups can still be made offline.")
        Button(onClick = onBackup, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.CloudUpload, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (tamil) "இப்போது Backup செய்" else "Back up now")
        }
        OutlinedButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.CloudDownload, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(if (tamil) "Backup-ஐ Restore செய்" else "Restore from backup")
        }
        Text(if (tamil) "Restore செய்தால் தற்போதைய பதிவுகள் தேர்ந்தெடுத்த backup பதிவுகளால் மாற்றப்படும்." else "Restore replaces the records currently on this phone with the selected backup.")
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
    }
}

private val flowerNames = listOf("மல்லிகை", "முல்லை", "ஜாதி மல்லி", "கனகாம்பரம்", "ரோஜா", "அரளி", "செவ்வந்தி", "சம்பங்கி", "வடமல்லி", "கோழிக்கொண்டை", "மரிக்கொழுந்து", "துளசி", "தாமரை", "பன்னீர் ரோஜா", "சேவந்தி")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlowerInputPage(tamil: Boolean, farmers: List<String>, entries: List<String>,
    onSave: (String, String, Int, String, Double, String, Double) -> Unit, modifier: Modifier = Modifier) {
    var date by remember { mutableStateOf(java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.US).format(java.util.Date())) }
    var farmer by remember { mutableStateOf("") }
    var farmerExpanded by remember { mutableStateOf(false) }
    var flowerNo by remember { mutableIntStateOf(1) }
    var quantity by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("kg") }
    var rate by remember { mutableStateOf("") }
    val qty = quantity.toDoubleOrNull() ?: 0.0
    val price = rate.toDoubleOrNull() ?: 0.0
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(if (tamil) "வர்த்தகங்கள்" else "Trades", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(date, { date = it }, label = { Text(if (tamil) "தேதி (DD.MM.YYYY)" else "Date (DD.MM.YYYY)") }, modifier = Modifier.fillMaxWidth())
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
        ElevatedCard(Modifier.fillMaxWidth()) { Text((if (tamil) "மொத்த தொகை: ₹" else "Total: ₹") + "%.0f".format(kotlin.math.floor(qty * price)), Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge) }
        Button(onClick = {
            if (farmer.isNotBlank() && date.isNotBlank() && qty > 0 && price >= 0) {
                onSave(date.trim(), farmer.trim(), flowerNo, flowerNames[flowerNo-1], qty, unit, price)
                quantity = ""; rate = ""
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (tamil) "சப்ளையர் வர்த்தகத்தை சேமி" else "Save supplier trade") }
        HorizontalDivider()
        Text(if (tamil) "சமீபத்திய வர்த்தகங்கள்" else "Recent trades", style = MaterialTheme.typography.titleMedium)
        LazyColumn { items(entries) { Text(it, Modifier.fillMaxWidth().padding(vertical = 8.dp)) } }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TradesManagementPage(tamil: Boolean, db: CNDatabase, modifier: Modifier = Modifier) {
    var date by remember { mutableStateOf(java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.US).format(java.util.Date())) }
    var supplierCode by remember { mutableStateOf("") }; var supplier by remember { mutableStateOf("") }; var flower by remember { mutableStateOf(flowerNames.first()) }
    var weight by remember { mutableStateOf("") }; var unit by remember { mutableStateOf("kg") }; var price by remember { mutableStateOf("") }
    var arrears by remember { mutableStateOf("") }; var notes by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<Long?>(null) }; var buyerCode by remember { mutableStateOf("") }; var buyer by remember { mutableStateOf("") }
    var buyerWeight by remember { mutableStateOf("") }; var buyerPrice by remember { mutableStateOf("") }
    var buyerArrears by remember { mutableStateOf("") }; var buyerNotes by remember { mutableStateOf("") }
    var editingBuyerTradeNo by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }; var refresh by remember { mutableIntStateOf(0) }
    val suppliers=db.suppliers(); val buyers=db.buyers(); val trades=remember(refresh){db.tradeRows()}
    var editingSupplierId by remember { mutableStateOf<Long?>(null) }
    var deleteSupplierId by remember { mutableStateOf<Long?>(null) }
    var deleteBuyerNo by remember { mutableStateOf<String?>(null) }
    var showAddBuyer by remember { mutableStateOf(false) }
    var newBuyerCode by remember { mutableStateOf("") }; var newBuyerName by remember { mutableStateOf("") }
    var newBuyerPhone by remember { mutableStateOf("") }; var newBuyerPlace by remember { mutableStateOf("") }
    var newBuyerWeight by remember { mutableStateOf("") }; var newBuyerPrice by remember { mutableStateOf("") }
    var newBuyerArrears by remember { mutableStateOf("") }; var newBuyerNotes by remember { mutableStateOf("") }
    val scrollState=rememberScrollState()
    val scope=rememberCoroutineScope()
    val chosen=trades.firstOrNull{it.id==selectedId} ?: trades.firstOrNull()
    val q=weight.toDoubleOrNull()?:0.0; val p=price.toDoubleOrNull()?:0.0
    val bq=buyerWeight.toDoubleOrNull()?:0.0; val bp=buyerPrice.toDoubleOrNull()?:0.0
    Column(modifier.fillMaxSize().verticalScroll(scrollState).padding(16.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(if(tamil)"சப்ளையர் வர்த்தகம்" else "Supplier trade",style=MaterialTheme.typography.titleLarge)
        OutlinedTextField(date,{date=it},label={Text("Date (DD.MM.YYYY)")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        OutlinedTextField(supplierCode,{value ->
            supplierCode=value.trim()
            val person=db.accountByCode(supplierCode)
            if(person!=null && person[2]=="Supplier") { supplier=person[0]; message="" }
            else { supplier=""; if(supplierCode.isNotBlank()) message="Supplier code not found. Check People registration." }
        },label={Text("Supplier Code")},modifier=Modifier.fillMaxWidth(),singleLine=true)
        OutlinedTextField(supplier,{},readOnly=true,label={Text("Supplier Name (auto)")},modifier=Modifier.fillMaxWidth())
        if(suppliers.isEmpty()) Text("Add Supplier in People first.",color=MaterialTheme.colorScheme.error)
        var fe by remember{mutableStateOf(false)}
        ExposedDropdownMenuBox(fe,{fe=!fe}) {
            OutlinedTextField(flower,{},readOnly=true,label={Text("மலர் வகை")},trailingIcon={ExposedDropdownMenuDefaults.TrailingIcon(fe)},modifier=Modifier.menuAnchor().fillMaxWidth())
            ExposedDropdownMenu(fe,{fe=false}){flowerNames.forEach{DropdownMenuItem(text={Text(it)},onClick={flower=it;fe=false})}}
        }
        OutlinedTextField(price,{price=it},label={Text("Supplier price")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(weight,{weight=it},label={Text("Weight")},modifier=Modifier.fillMaxWidth())
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){FilterChip(unit=="kg",{unit="kg"},{Text("Kg")});FilterChip(unit=="gram",{unit="gram"},{Text("Gram")})}
        Text("Supplier total (round down): ₹${kotlin.math.floor(q*p).toLong()}",style=MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedTextField(arrears,{arrears=it},label={Text("R.பற்று")},modifier=Modifier.weight(1f));OutlinedTextField(notes,{notes=it},label={Text("Notes")},modifier=Modifier.weight(1f))}
        Button(onClick={
            val parsed=runCatching{java.text.SimpleDateFormat("dd.MM.yyyy",java.util.Locale.US).apply{isLenient=false}.parse(date)?.let{java.text.SimpleDateFormat("dd.MM.yyyy",java.util.Locale.US).format(it)}}.getOrNull()
            if(parsed!=date||supplier.isBlank()||q<=0||p<0) message="Check date, supplier, weight and price."
            else {
                val ok=if(editingSupplierId!=null) db.updateSupplierTrade(editingSupplierId!!,date,supplier,flower,q,unit,p,arrears.toDoubleOrNull()?:0.0,notes)
                    else db.saveSupplierTrade(date,supplier,flower,q,unit,p,arrears.toDoubleOrNull()?:0.0,notes)
                if(ok){message=if(editingSupplierId!=null)"Supplier trade updated" else "Supplier trade saved";editingSupplierId=null;weight="";price="";arrears="";notes="";refresh++}
                else message="Could not save. Check allocated weight and details."
            }
        },modifier=Modifier.fillMaxWidth(),enabled=suppliers.isNotEmpty()){Text(if(editingSupplierId!=null)"Save changes" else "Save supplier trade")}
        if(editingSupplierId!=null) TextButton(onClick={editingSupplierId=null;weight="";price="";arrears="";notes=""}){Text("Cancel edit")}
        if(message.isNotBlank()) Text(message,color=MaterialTheme.colorScheme.primary)
        HorizontalDivider();Text(if(tamil)"வாங்குபவர் ஒதுக்கீடு" else "Buyer allocation",style=MaterialTheme.typography.titleLarge)
        if(chosen!=null){
            var te by remember{mutableStateOf(false)}
            ExposedDropdownMenuBox(te,{te=!te}){
                OutlinedTextField("${chosen.tradeNo} • ${chosen.supplier} • ${chosen.unsold} ${chosen.unit} left",{},readOnly=true,label={Text("Supplier trade")},trailingIcon={ExposedDropdownMenuDefaults.TrailingIcon(te)},modifier=Modifier.menuAnchor().fillMaxWidth())
                ExposedDropdownMenu(te,{te=false}){trades.forEach{t->DropdownMenuItem(text={Text("${t.tradeNo} • ${t.supplier} • ${t.unsold} ${t.unit} left")},onClick={selectedId=t.id;te=false})}}
            }
            OutlinedTextField(buyerCode,{value ->
                buyerCode=value.trim()
                val person=db.accountByCode(buyerCode)
                if(person!=null && person[2]=="Buyer") { buyer=person[0]; message="" }
                else { buyer=""; if(buyerCode.isNotBlank()) message="Buyer code not found. Check People registration." }
            },label={Text("Buyer Code")},modifier=Modifier.fillMaxWidth(),singleLine=true)
            OutlinedTextField(buyer,{},readOnly=true,label={Text("Buyer Name (auto)")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(buyerPrice,{buyerPrice=it},label={Text("Buyer price")},modifier=Modifier.fillMaxWidth())
            OutlinedTextField(buyerWeight,{buyerWeight=it},label={Text("Buyer weight")},modifier=Modifier.fillMaxWidth())
            Text("Buyer total (round up): ₹${kotlin.math.ceil(bq*bp).toLong()}",style=MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedTextField(buyerArrears,{buyerArrears=it},label={Text("R.Cash")},modifier=Modifier.weight(1f));OutlinedTextField(buyerNotes,{buyerNotes=it},label={Text("Notes")},modifier=Modifier.weight(1f))}
            Text("Remaining: ${chosen.unsold} ${chosen.unit}")
            Button(onClick={
                if(buyers.isEmpty()) message="Add Buyer in People first."
                else if(editingBuyerTradeNo!=null) {
                    val err=db.updateBuyerTrade(editingBuyerTradeNo!!,buyer,bq,bp,buyerArrears.toDoubleOrNull()?:0.0,buyerNotes)
                    if(err==null){message="Buyer trade updated";editingBuyerTradeNo=null;buyerWeight="";buyerPrice="";buyerArrears="";buyerNotes="";refresh++}else message=err
                } else {val err=db.saveBuyerTrade(chosen.id,buyer,bq,bp,buyerArrears.toDoubleOrNull()?:0.0,buyerNotes)
                    if(err==null){message="Buyer trade saved";buyerWeight="";buyerPrice="";buyerArrears="";buyerNotes="";refresh++}else message=err}
            },modifier=Modifier.fillMaxWidth(),enabled=buyers.isNotEmpty()){Text(if(editingBuyerTradeNo!=null)"Save changes" else "Save buyer trade")}
            if(editingBuyerTradeNo!=null) TextButton(onClick={editingBuyerTradeNo=null;buyerWeight="";buyerPrice="";buyerArrears="";buyerNotes=""}){Text("Cancel edit")}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Text("Buyer allocations",style=MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick={showAddBuyer=true},contentPadding=PaddingValues(horizontal=10.dp,vertical=4.dp)){Text("+ Add Buyer")}
            }
            db.buyerEditRows(chosen.id).forEach{row->
                ElevatedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(8.dp)){
                    Text(db.buyerRows(chosen.id).firstOrNull{it.startsWith(row[0])}?:row[0])
                    Row {
                        TextButton(onClick={editingBuyerTradeNo=row[0];buyer=row[1];buyerCode=db.codeByName(row[1],"Buyer");buyerWeight=row[2];buyerPrice=row[3];buyerArrears=row[4];buyerNotes=row[5];message="Editing ${row[0]}"}){Text("Edit")}
                        TextButton(onClick={deleteBuyerNo=row[0]}){Text("Delete")}
                    }
                }}
            }
        } else Text("Save a supplier trade first.")
        if(db.hasUndoTrade()) OutlinedButton(onClick={if(db.undoDeleteTrade()){message="Trade restored";refresh++}}){Text("Undo last trade deletion")}
        if(showAddBuyer) AlertDialog(
            onDismissRequest={showAddBuyer=false},title={Text("Add Buyer for Unsold Weight")},
            text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("Unsold balance: ${chosen?.unsold ?: 0.0} ${chosen?.unit ?: ""}")
                OutlinedTextField(newBuyerCode,{value ->
                    newBuyerCode=value.trim()
                    val person=db.accountByCode(newBuyerCode)
                    if(person!=null && person[2]=="Buyer") newBuyerName=person[0]
                },label={Text("Buyer Code")},singleLine=true)
                OutlinedTextField(newBuyerName,{newBuyerName=it},label={Text("Buyer Name")},singleLine=true)
                OutlinedTextField(newBuyerPhone,{newBuyerPhone=it},label={Text("Phone (new buyer)")},singleLine=true)
                OutlinedTextField(newBuyerPlace,{newBuyerPlace=it},label={Text("Place (new buyer)")},singleLine=true)
                OutlinedTextField(newBuyerPrice,{newBuyerPrice=it},label={Text("Buyer Price")},singleLine=true)
                OutlinedTextField(newBuyerWeight,{newBuyerWeight=it},label={Text("Weight to allocate")},singleLine=true)
                Text("Buyer total (round up): ₹${kotlin.math.ceil((newBuyerWeight.toDoubleOrNull()?:0.0)*(newBuyerPrice.toDoubleOrNull()?:0.0)).toLong()}")
                OutlinedTextField(newBuyerArrears,{newBuyerArrears=it},label={Text("R.Cash")},singleLine=true)
                OutlinedTextField(newBuyerNotes,{newBuyerNotes=it},label={Text("Notes")},singleLine=true)
            }},
            confirmButton={TextButton(onClick={
                val id=chosen?.id
                val err=if(id==null) "Select a supplier trade first." else db.addBuyerAndAllocate(
                    id,newBuyerCode,newBuyerName,newBuyerPhone,newBuyerPlace,
                    newBuyerWeight.toDoubleOrNull()?:0.0,newBuyerPrice.toDoubleOrNull()?:-1.0,
                    newBuyerArrears.toDoubleOrNull()?:0.0,newBuyerNotes)
                if(err==null){
                    buyerCode=newBuyerCode; buyer=newBuyerName
                    newBuyerCode="";newBuyerName="";newBuyerPhone="";newBuyerPlace=""
                    newBuyerWeight="";newBuyerPrice="";newBuyerArrears="";newBuyerNotes=""
                    showAddBuyer=false;message="Buyer added and unsold weight allocated.";refresh++
                } else message=err
            }){Text("Save & Allocate")}},
            dismissButton={TextButton(onClick={showAddBuyer=false}){Text("Cancel")}}
        )
        deleteSupplierId?.let { id -> AlertDialog(
            onDismissRequest={deleteSupplierId=null},title={Text("Delete supplier trade?")},
            text={Text("This also removes its buyer allocations. You can undo this deletion.")},
            confirmButton={TextButton(onClick={if(db.deleteSupplierTrade(id)){message="Supplier trade and allocations deleted. Undo is available.";refresh++};deleteSupplierId=null}){Text("Delete")}},
            dismissButton={TextButton(onClick={deleteSupplierId=null}){Text("Cancel")}}
        )}
        deleteBuyerNo?.let { no -> AlertDialog(
            onDismissRequest={deleteBuyerNo=null},title={Text("Delete buyer allocation?")},
            text={Text("You can undo this deletion.")},
            confirmButton={TextButton(onClick={if(db.deleteBuyerTrade(no)){message="Buyer allocation deleted. Undo is available.";refresh++};deleteBuyerNo=null}){Text("Delete")}},
            dismissButton={TextButton(onClick={deleteBuyerNo=null}){Text("Cancel")}}
        )}
        HorizontalDivider();Text("Supplier trades / unsold weight",style=MaterialTheme.typography.titleLarge)
        trades.forEach{t->ElevatedCard(Modifier.fillMaxWidth()){Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(t.tradeNo,style=MaterialTheme.typography.titleMedium);Text("${t.date} • ${t.supplier} • ${t.flower}")
            Text("${t.weight} ${t.unit} × ₹${t.price} = ₹${t.total.toLong()}")
            Text("Allocated: ${t.sold} ${t.unit}    Unsold: ${t.unsold} ${t.unit}",color=MaterialTheme.colorScheme.primary)
            Text("R.பற்று ₹${t.arrears} • ${t.notes}")
            Row {
                TextButton(onClick={editingSupplierId=t.id;date=t.date;supplier=t.supplier;supplierCode=db.codeByName(t.supplier,"Supplier");flower=t.flower;weight=t.weight.toString();unit=t.unit;price=t.price.toString();arrears=t.arrears.toString();notes=t.notes;message="Editing ${t.tradeNo}";scope.launch { scrollState.animateScrollTo(0) }}){Text("Edit")}
                TextButton(onClick={deleteSupplierId=t.id}){Text("Delete")}
            }
        }}}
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
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            history.forEach { entry -> Text(entry, Modifier.fillMaxWidth().padding(vertical = 8.dp)) }
        }
    }
}

@Composable
private fun HomePage(tamil: Boolean, people: Int, bills: Int, onNavigate: (String) -> Unit, modifier: Modifier = Modifier) {
    val sections = listOf(
        Triple("People", if (tamil) "நபர்கள்" else "People", Icons.Default.People),
        Triple("Trades", if (tamil) "வர்த்தகம்" else "Trades", Icons.Default.LocalFlorist),
        Triple("Billing", if (tamil) "பில்லிங்" else "Billing", Icons.Default.ReceiptLong),
        Triple("Account", if (tamil) "கணக்கு தேடல்" else "Account lookup", Icons.Default.ManageSearch),
        Triple("Ledger", if (tamil) "கணக்கு" else "Ledger", Icons.Default.AccountBalance),
        Triple("Reports", if (tamil) "அறிக்கைகள்" else "Reports", Icons.Default.BarChart),
        Triple("Backup", if (tamil) "காப்புப்பிரதி" else "Backup", Icons.Default.CloudUpload)
    )
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        Text(if (tamil) "ஒரு பகுதியைத் தேர்ந்தெடுக்கவும்" else "Open a section", style = MaterialTheme.typography.titleMedium)
        sections.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (destination, label, icon) ->
                    ElevatedCard(onClick = { onNavigate(destination) }, modifier = Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text(label, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Text(if (tamil) "குறிப்பு: இது ஆரம்ப கட்டம். அசல் செயலியின் கணக்கீட்டு விதிகள் அடுத்த கட்டத்தில் சேர்க்கப்படும்." else "Foundation build: original app calculations and detailed screens are still to be implemented.")
    }
}

@Composable
private fun PeoplePage(tamil: Boolean, people: List<String>, db: CNDatabase, onAdd: (String, String, String, String, String) -> Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier) {
    var code by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var place by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("Supplier") }
    var message by remember { mutableStateOf("") }
    var deleteCode by remember { mutableStateOf<String?>(null) }
    var editingCode by remember { mutableStateOf<String?>(null) }
    var undoAvailable by remember { mutableStateOf(db.hasUndoPerson()) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Text(if (tamil) "நபர் பதிவு" else "Add person", style = MaterialTheme.typography.titleLarge) }
        item { OutlinedTextField(code, { code = it.trim() }, label = { Text(if (tamil) "குறியீட்டு எண்" else "Code number") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item { OutlinedTextField(name, { name = it }, label = { Text(if (tamil) "பெயர்" else "Name") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item { OutlinedTextField(phone, { phone = it }, label = { Text(if (tamil) "தொலைபேசி" else "Phone number") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item { OutlinedTextField(place, { place = it }, label = { Text(if (tamil) "ஊர் / இடம்" else "Place") }, modifier = Modifier.fillMaxWidth(), singleLine = true) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (tamil) "வகை / Type" else "Person type", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(selected = type == "Supplier", onClick = { type = "Supplier" }, label = { Text(if (tamil) "சப்ளையர்" else "Supplier") })
                    FilterChip(selected = type == "Buyer", onClick = { type = "Buyer" }, label = { Text(if (tamil) "வாங்குபவர்" else "Buyer") })
                }
            }
        }
        if (message.isNotBlank()) item { Text(message, color = MaterialTheme.colorScheme.error) }
        item {
            Button(onClick = {
                if (name.isBlank() || code.isBlank()) {
                    message = if (tamil) "பெயர் மற்றும் குறியீட்டு எண்ணை உள்ளிடவும்" else "Enter both name and code."
                } else {
                    val wasEditing = editingCode != null
                    val result = runCatching {
                        if (!wasEditing) onAdd(code.trim(), name.trim(), phone.trim(), place.trim(), type)
                        else db.updatePerson(editingCode!!, code.trim(), name.trim(), phone.trim(), place.trim(), type)
                    }
                    if (result.isSuccess && result.getOrDefault(false)) {
                        code = ""; name = ""; phone = ""; place = ""; type = "Supplier"
                        editingCode = null
                        message = if (wasEditing) "Changes saved." else "Person saved."
                        onRefresh()
                        undoAvailable = db.hasUndoPerson()
                    } else {
                        message = result.exceptionOrNull()?.message ?: if (tamil) "இந்த குறியீடு ஏற்கனவே உள்ளது அல்லது சேமிக்க முடியவில்லை" else "That code is already in use, or the person could not be saved."
                    }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (editingCode != null) "Save changes" else if (tamil) "சேமி" else "Save") }
        }
        if (editingCode != null) item {
            TextButton(onClick = { editingCode = null; code = ""; name = ""; phone = ""; place = ""; type = "Supplier"; message = "" }) { Text("Cancel edit") }
        }
        item { HorizontalDivider() }
        item { Text(if (tamil) "நபர்கள் மற்றும் குறியீடுகள்" else "Saved People", style = MaterialTheme.typography.titleMedium) }
        if (undoAvailable) item {
            OutlinedButton(onClick = { if (db.undoDeletePerson()) { undoAvailable = false; message = "Person restored"; onRefresh() } }) { Text("Undo last deletion") }
        }
        items(people) { person ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(person, Modifier.weight(1f).padding(12.dp))
                TextButton(onClick = {
                    val c = person.substringBefore(" •")
                    db.accountByCode(c)?.let { p -> editingCode = c; code = p[3]; name = p[0]; phone = p[1]; type = p[2]; place = p[4]; message = "" }
                }) { Text("Edit") }
                TextButton(onClick = { deleteCode = person.substringBefore(" •") }) { Text("Delete") }
            }
        }
    }

    if (deleteCode != null) AlertDialog(
        onDismissRequest = { deleteCode = null },
        title = { Text("Delete this person?") },
        text = { Text("Existing bills and trade records will be preserved. You can undo this deletion.") },
        confirmButton = { TextButton(onClick = {
            val codeToDelete = deleteCode
            if (codeToDelete != null && db.deletePerson(codeToDelete)) { undoAvailable = true; message = "Person deleted. Tap Undo to restore."; onRefresh() }
            deleteCode = null
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleteCode = null }) { Text("Cancel") } }
    )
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