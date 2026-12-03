package org.dip.dairy.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

data class ItemRecord(val name: String, val defaultUnit: String, val rate: Double)
data class CustomerRecord(val uniqueId: String, val name: String, val phone: String, val address: String)
data class CustomerDueRow(val uniqueId: String, val name: String, val phone: String, val address: String, val netDue: Double)
data class EmployeeRecord(val uniqueId: String, val name: String, val phone: String, val address: String, val baseSalary: Double)
data class EmployeeBalanceRow(
    val uniqueId: String,
    val name: String,
    val phone: String,
    val address: String,
    val baseSalary: Double,
    val netPayable: Double
)
data class CustomerHistory(
    val totalPurchases: Double,
    val creditSales: Double,
    val totalPaid: Double,
    val netDue: Double,
    val lines: List<String>
)
data class EmployeeHistory(
    val due: Double,
    val advance: Double,
    val paid: Double,
    val netPayable: Double,
    val lines: List<String>
)
data class LogRowData(val displayText: String, val tableName: String, val rowId: Long, val detailText: String)
data class StockRowData(val displayText: String, val itemName: String)
data class DashboardSnapshot(
    val topItems: List<ItemRecord>,
    val productionRows: List<LogRowData>,
    val stockRows: List<StockRowData>,
    val inventoryLogRows: List<LogRowData>,
    val salesRows: List<LogRowData>,
    val paymentRows: List<LogRowData>,
    val salaryRows: List<LogRowData>
)

data class Quadruple(val first: Double, val second: Double, val third: Double, val fourth: Double)

object Formatters {
    private val usSymbols = DecimalFormatSymbols(Locale.US)
    private val gFormat = DecimalFormat("0.######", usSymbols)
    private val comma0 = DecimalFormat("#,##0", usSymbols)
    private val comma2 = DecimalFormat("#,##0.00", usSymbols)
    private val twoDec = DecimalFormat("0.00", usSymbols)

    fun g(v: Double): String {
        val clean = if (v == -0.0) 0.0 else v
        return gFormat.format(clean)
    }

    fun c0(v: Double): String = comma0.format(if (v == -0.0) 0.0 else v)
    fun c2(v: Double): String = comma2.format(if (v == -0.0) 0.0 else v)
    fun f2(v: Double): String = twoDec.format(if (v == -0.0) 0.0 else v)

    fun titleCase(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split(Regex("\\s+")).joinToString(" ") { word ->
            if (word.isEmpty()) ""
            else word.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }
        }
    }

    fun nowTimestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
}

class DairyDatabase(private val context: Context) : SQLiteOpenHelper(context, DB_NAME, null, 1) {

    companion object {
        const val DB_NAME = "dairy_business.db"
        val DEFAULT_UNITS = listOf("Liters", "Kg", "Packets", "Bags", "Grams", "Ml")
        val DEFAULT_DAIRY_ITEMS = listOf(
            ItemRecord("Milk", "Liters", 0.0),
            ItemRecord("Ghee", "Kg", 0.0),
            ItemRecord("Butter", "Kg", 0.0),
            ItemRecord("Yogurt", "Liters", 0.0),
            ItemRecord("Paneer", "Kg", 0.0),
            ItemRecord("Churpi", "Kg", 0.0)
        )
        private val EXPORT_TABLES = listOf(
            "units",
            "items",
            "customers",
            "employees",
            "production",
            "inventory",
            "inventory_logs",
            "sales",
            "payments",
            "salary"
        )
    }

    init {
        writableDatabase.enableWriteAheadLogging()
        writableDatabase.rawQuery("PRAGMA synchronous=NORMAL;", null).use { it.moveToFirst() }
        ensureSchemaAndSeed(writableDatabase)
    }

    override fun onCreate(db: SQLiteDatabase) {
        ensureSchemaAndSeed(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        ensureSchemaAndSeed(db)
    }

    private fun hasColumn(db: SQLiteDatabase, table: String, colName: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIdx >= 0 && cursor.getString(nameIdx) == colName) return true
            }
        }
        return false
    }

    private fun ensureSchemaAndSeed(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS units (name TEXT PRIMARY KEY)")
        db.rawQuery("SELECT COUNT(*) FROM units", null).use { c ->
            if (c.moveToFirst() && c.getInt(0) == 0) {
                DEFAULT_UNITS.forEach { u ->
                    db.execSQL("INSERT OR IGNORE INTO units (name) VALUES (?)", arrayOf(u))
                }
            }
        }

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS items (
                name TEXT PRIMARY KEY,
                default_unit TEXT,
                rate REAL DEFAULT 0
            )"""
        )
        if (!hasColumn(db, "items", "rate")) {
            db.execSQL("ALTER TABLE items ADD COLUMN rate REAL DEFAULT 0")
        }
        db.rawQuery("SELECT COUNT(*) FROM items", null).use { c ->
            if (c.moveToFirst() && c.getInt(0) == 0) {
                DEFAULT_DAIRY_ITEMS.forEach { item ->
                    db.execSQL(
                        "INSERT OR IGNORE INTO items (name, default_unit, rate) VALUES (?, ?, ?)",
                        arrayOf(item.name, item.defaultUnit, item.rate)
                    )
                }
            }
        }

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS customers (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                unique_id TEXT UNIQUE,
                name TEXT,
                phone TEXT,
                address TEXT
            )"""
        )

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS employees (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                unique_id TEXT UNIQUE,
                name TEXT,
                phone TEXT,
                address TEXT,
                base_salary REAL DEFAULT 0
            )"""
        )
        if (!hasColumn(db, "employees", "base_salary")) {
            db.execSQL("ALTER TABLE employees ADD COLUMN base_salary REAL DEFAULT 0")
        }

        db.execSQL(
            """CREATE TABLE IF NOT EXISTS production (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date TEXT,
                item TEXT,
                quantity REAL,
                unit TEXT
            )"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS inventory (
                item TEXT PRIMARY KEY,
                stock REAL,
                unit TEXT
            )"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS inventory_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date TEXT,
                item TEXT,
                change_qty REAL,
                unit TEXT,
                reason TEXT
            )"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS sales (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date TEXT,
                customer TEXT,
                item TEXT,
                quantity REAL,
                unit TEXT,
                total_amount REAL,
                payment_status TEXT
            )"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS payments (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date TEXT,
                party_name TEXT,
                type TEXT,
                amount REAL,
                note TEXT
            )"""
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS salary (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date TEXT,
                staff_name TEXT,
                tx_type TEXT,
                amount REAL
            )"""
        )

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sales_cust ON sales(customer, payment_status)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pay_party ON payments(party_name, type)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sal_staff ON salary(staff_name, tx_type)")
    }

    // ---------------- UNITS ----------------
    fun getAllUnits(): List<String> {
        val list = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT name FROM units ORDER BY rowid ASC", null).use { c ->
            while (c.moveToNext()) list.add(c.getString(0))
        }
        return if (list.isNotEmpty()) list else DEFAULT_UNITS
    }

    fun addUnit(unitName: String): String? {
        val clean = Formatters.titleCase(unitName)
        if (clean.isEmpty()) return null
        writableDatabase.execSQL("INSERT OR IGNORE INTO units (name) VALUES (?)", arrayOf(clean))
        return clean
    }

    fun removeUnit(unitName: String) {
        val clean = Formatters.titleCase(unitName)
        if (clean.isEmpty()) return
        writableDatabase.execSQL("DELETE FROM units WHERE LOWER(name) = LOWER(?)", arrayOf(clean))
    }

    // ---------------- CUSTOMERS & EMPLOYEES ----------------
    fun getNextUid(isCustomer: Boolean): String {
        val tbl = if (isCustomer) "customers" else "employees"
        val prefix = if (isCustomer) "CUST" else "EMP"
        readableDatabase.rawQuery("SELECT COALESCE(MAX(id), 0) + 1 FROM $tbl", null).use { c ->
            val nextId = if (c.moveToFirst()) c.getInt(0) else 1
            return String.format(Locale.US, "%s-%03d", prefix, nextId)
        }
    }

    fun addCustomer(name: String, phone: String = "", address: String = ""): CustomerRecord? {
        val cleanName = Formatters.titleCase(name)
        if (cleanName.isEmpty()) return null
        val cleanPhone = phone.trim()
        val cleanAddr = Formatters.titleCase(address)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("name", cleanName)
                put("phone", cleanPhone)
                put("address", cleanAddr)
            }
            val rowId = db.insert("customers", null, cv)
            val uid = String.format(Locale.US, "CUST-%03d", rowId)
            db.execSQL("UPDATE customers SET unique_id = ? WHERE id = ?", arrayOf(uid, rowId))
            db.setTransactionSuccessful()
            return CustomerRecord(uid, cleanName, cleanPhone, cleanAddr)
        } finally {
            db.endTransaction()
        }
    }

    fun updateCustomerDetails(uid: String, name: String, phone: String, address: String): CustomerRecord? {
        val cleanName = Formatters.titleCase(name)
        if (cleanName.isEmpty()) return null
        val cleanPhone = phone.trim()
        val cleanAddr = Formatters.titleCase(address)
        writableDatabase.execSQL(
            "UPDATE customers SET name = ?, phone = ?, address = ? WHERE unique_id = ?",
            arrayOf(cleanName, cleanPhone, cleanAddr, uid)
        )
        return CustomerRecord(uid, cleanName, cleanPhone, cleanAddr)
    }

    fun getCustomerByUid(uid: String): CustomerRecord? {
        readableDatabase.rawQuery(
            "SELECT unique_id, name, phone, address FROM customers WHERE unique_id = ?",
            arrayOf(uid.trim())
        ).use { c ->
            if (!c.moveToFirst()) return null
            return CustomerRecord(
                uniqueId = c.getString(0) ?: "",
                name = c.getString(1) ?: "",
                phone = c.getString(2) ?: "",
                address = c.getString(3) ?: ""
            )
        }
    }

    fun getCustomersWithDues(): List<CustomerDueRow> {
        val sql = """
            SELECT
                c.unique_id,
                c.name,
                c.phone,
                c.address,
                COALESCE((
                    SELECT SUM(s.total_amount) FROM sales s
                    WHERE s.payment_status = 'Credit'
                    AND (s.customer = c.unique_id || ' - ' || c.name
                         OR s.customer LIKE c.unique_id || ' - %'
                         OR LOWER(s.customer) = LOWER(c.name))
                ), 0) -
                COALESCE((
                    SELECT SUM(p.amount) FROM payments p
                    WHERE p.type LIKE 'Received%'
                    AND (p.party_name = c.unique_id || ' - ' || c.name
                         OR p.party_name LIKE c.unique_id || ' - %'
                         OR LOWER(p.party_name) = LOWER(c.name))
                ), 0) AS net_due
            FROM customers c
            ORDER BY c.name ASC
        """.trimIndent()
        val out = mutableListOf<CustomerDueRow>()
        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    CustomerDueRow(
                        uniqueId = c.getString(0) ?: "",
                        name = c.getString(1) ?: "",
                        phone = c.getString(2) ?: "",
                        address = c.getString(3) ?: "",
                        netDue = c.getDouble(4)
                    )
                )
            }
        }
        return out
    }

    fun getCustomerBalance(label: String): Triple<Double, Double, Double> {
        val cleanLbl = label.trim()
        if (cleanLbl.isEmpty() || cleanLbl.equals("Walk-in Customer", ignoreCase = true)) {
            return Triple(0.0, 0.0, 0.0)
        }
        val db = readableDatabase
        val uidPrefix = if (cleanLbl.startsWith("CUST-")) cleanLbl.substringBefore(" - ").trim() else null
        val creditTotal: Double
        val receivedTotal: Double
        if (uidPrefix != null) {
            db.rawQuery(
                """SELECT COALESCE(SUM(total_amount), 0) FROM sales
                   WHERE payment_status = 'Credit'
                   AND (customer = ? OR customer LIKE ?)""",
                arrayOf(cleanLbl, "$uidPrefix - %")
            ).use { it.moveToFirst(); creditTotal = it.getDouble(0) }
            db.rawQuery(
                """SELECT COALESCE(SUM(amount), 0) FROM payments
                   WHERE type LIKE 'Received%'
                   AND (party_name = ? OR party_name LIKE ?)""",
                arrayOf(cleanLbl, "$uidPrefix - %")
            ).use { it.moveToFirst(); receivedTotal = it.getDouble(0) }
        } else {
            db.rawQuery(
                """SELECT COALESCE(SUM(total_amount), 0) FROM sales
                   WHERE payment_status = 'Credit' AND LOWER(customer) = LOWER(?)""",
                arrayOf(cleanLbl)
            ).use { it.moveToFirst(); creditTotal = it.getDouble(0) }
            db.rawQuery(
                """SELECT COALESCE(SUM(amount), 0) FROM payments
                   WHERE type LIKE 'Received%' AND LOWER(party_name) = LOWER(?)""",
                arrayOf(cleanLbl)
            ).use { it.moveToFirst(); receivedTotal = it.getDouble(0) }
        }
        return Triple(creditTotal, receivedTotal, creditTotal - receivedTotal)
    }

    fun getCustomerFullHistory(uid: String, name: String): CustomerHistory {
        val db = readableDatabase
        val fullLbl = "$uid - $name"
        val combined = mutableListOf<Pair<String, String>>()
        var totalPurchases = 0.0
        var creditSales = 0.0
        var totalPaid = 0.0

        db.rawQuery(
            """SELECT id, date, item, quantity, unit, total_amount, payment_status
               FROM sales
               WHERE customer = ? OR customer LIKE ? OR LOWER(customer) = LOWER(?)
               ORDER BY id DESC""",
            arrayOf(fullLbl, "$uid - %", name)
        ).use { c ->
            while (c.moveToNext()) {
                val dt = c.getString(1) ?: ""
                val item = c.getString(2) ?: ""
                val qty = c.getDouble(3)
                val unit = c.getString(4) ?: ""
                val amt = c.getDouble(5)
                val status = c.getString(6) ?: ""
                totalPurchases += amt
                if (status == "Credit") creditSales += amt
                combined.add(dt to "[$dt] BUY | ${Formatters.g(qty)} $unit $item = Rs.${Formatters.g(amt)} ($status)")
            }
        }

        db.rawQuery(
            """SELECT id, date, type, amount, note
               FROM payments
               WHERE party_name = ? OR party_name LIKE ? OR LOWER(party_name) = LOWER(?)
               ORDER BY id DESC""",
            arrayOf(fullLbl, "$uid - %", name)
        ).use { c ->
            while (c.moveToNext()) {
                val dt = c.getString(1) ?: ""
                val pType = c.getString(2) ?: ""
                val amt = c.getDouble(3)
                val note = c.getString(4) ?: ""
                if (pType.startsWith("Received")) totalPaid += amt
                val tag = if (pType.startsWith("Received")) "PAID DUE" else "REFUND/OUT"
                val noteStr = if (note.isNotEmpty()) " ($note)" else ""
                combined.add(dt to "[$dt] $tag | Rs.${Formatters.g(amt)}$noteStr")
            }
        }

        combined.sortByDescending { it.first }
        return CustomerHistory(
            totalPurchases = totalPurchases,
            creditSales = creditSales,
            totalPaid = totalPaid,
            netDue = creditSales - totalPaid,
            lines = combined.map { it.second }
        )
    }

    fun addEmployee(name: String, phone: String = "", address: String = "", baseSalary: Double = 0.0): EmployeeRecord? {
        val cleanName = Formatters.titleCase(name)
        if (cleanName.isEmpty()) return null
        val cleanPhone = phone.trim()
        val cleanAddr = Formatters.titleCase(address)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("name", cleanName)
                put("phone", cleanPhone)
                put("address", cleanAddr)
                put("base_salary", baseSalary)
            }
            val rowId = db.insert("employees", null, cv)
            val uid = String.format(Locale.US, "EMP-%03d", rowId)
            db.execSQL("UPDATE employees SET unique_id = ? WHERE id = ?", arrayOf(uid, rowId))
            db.setTransactionSuccessful()
            return EmployeeRecord(uid, cleanName, cleanPhone, cleanAddr, baseSalary)
        } finally {
            db.endTransaction()
        }
    }

    fun updateEmployeeDetails(uid: String, phone: String, address: String, baseSalary: Double) {
        writableDatabase.execSQL(
            "UPDATE employees SET phone = ?, address = ?, base_salary = ? WHERE unique_id = ?",
            arrayOf(phone.trim(), Formatters.titleCase(address), baseSalary, uid)
        )
    }

    fun getEmployeesWithBalances(): List<EmployeeBalanceRow> {
        val sql = """
            SELECT
                e.unique_id,
                e.name,
                e.phone,
                e.address,
                COALESCE(e.base_salary, 0),
                COALESCE((
                    SELECT SUM(CASE WHEN s.tx_type = 'Monthly Due' THEN s.amount ELSE -s.amount END)
                    FROM salary s
                    WHERE s.staff_name = e.unique_id || ' - ' || e.name
                       OR s.staff_name LIKE e.unique_id || ' - %'
                       OR LOWER(s.staff_name) = LOWER(e.name)
                ), 0) AS net_payable
            FROM employees e
            ORDER BY e.name ASC
        """.trimIndent()
        val out = mutableListOf<EmployeeBalanceRow>()
        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    EmployeeBalanceRow(
                        uniqueId = c.getString(0) ?: "",
                        name = c.getString(1) ?: "",
                        phone = c.getString(2) ?: "",
                        address = c.getString(3) ?: "",
                        baseSalary = c.getDouble(4),
                        netPayable = c.getDouble(5)
                    )
                )
            }
        }
        return out
    }

    fun getEmployeeByLabel(label: String): EmployeeRecord? {
        val db = readableDatabase
        val cursor = if (label.startsWith("EMP-")) {
            val uid = label.substringBefore(" - ").trim()
            db.rawQuery(
                "SELECT unique_id, name, phone, address, COALESCE(base_salary, 0) FROM employees WHERE unique_id = ?",
                arrayOf(uid)
            )
        } else {
            db.rawQuery(
                "SELECT unique_id, name, phone, address, COALESCE(base_salary, 0) FROM employees WHERE LOWER(name) = LOWER(?)",
                arrayOf(label.trim())
            )
        }
        cursor.use { c ->
            if (!c.moveToFirst()) return null
            return EmployeeRecord(
                uniqueId = c.getString(0) ?: "",
                name = c.getString(1) ?: "",
                phone = c.getString(2) ?: "",
                address = c.getString(3) ?: "",
                baseSalary = c.getDouble(4)
            )
        }
    }

    fun getEmployeeBalance(label: String): Quadruple {
        val cleanLbl = label.trim()
        if (cleanLbl.isEmpty()) return Quadruple(0.0, 0.0, 0.0, 0.0)
        val db = readableDatabase
        val uidPrefix = if (cleanLbl.startsWith("EMP-")) cleanLbl.substringBefore(" - ").trim() else null
        val totals = mutableMapOf("Monthly Due" to 0.0, "Advance" to 0.0, "Salary Paid" to 0.0)
        val cursor = if (uidPrefix != null) {
            db.rawQuery(
                """SELECT tx_type, COALESCE(SUM(amount), 0) FROM salary
                   WHERE staff_name = ? OR staff_name LIKE ?
                   GROUP BY tx_type""",
                arrayOf(cleanLbl, "$uidPrefix - %")
            )
        } else {
            db.rawQuery(
                """SELECT tx_type, COALESCE(SUM(amount), 0) FROM salary
                   WHERE LOWER(staff_name) = LOWER(?)
                   GROUP BY tx_type""",
                arrayOf(cleanLbl)
            )
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                val txType = c.getString(0) ?: ""
                if (txType in totals) totals[txType] = c.getDouble(1)
            }
        }
        val due = totals["Monthly Due"] ?: 0.0
        val adv = totals["Advance"] ?: 0.0
        val paid = totals["Salary Paid"] ?: 0.0
        return Quadruple(due, adv, paid, due - adv - paid)
    }

    fun getEmployeeFullHistory(uid: String, name: String): EmployeeHistory {
        val fullLbl = "$uid - $name"
        val lines = mutableListOf<String>()
        readableDatabase.rawQuery(
            """SELECT id, date, tx_type, amount FROM salary
               WHERE staff_name = ? OR staff_name LIKE ? OR LOWER(staff_name) = LOWER(?)
               ORDER BY id DESC""",
            arrayOf(fullLbl, "$uid - %", name)
        ).use { c ->
            while (c.moveToNext()) {
                val dt = c.getString(1) ?: ""
                val txType = c.getString(2) ?: ""
                val amt = c.getDouble(3)
                lines.add("[$dt] $txType: Rs.${Formatters.g(amt)}")
            }
        }
        val bal = getEmployeeBalance(fullLbl)
        return EmployeeHistory(bal.first, bal.second, bal.third, bal.fourth, lines)
    }

    // ---------------- ITEMS & RATES ----------------
    fun addItem(name: String, defaultUnit: String, rate: Double = 0.0) {
        val cleanName = Formatters.titleCase(name)
        val cleanUnit = Formatters.titleCase(defaultUnit)
        if (cleanName.isEmpty() || cleanUnit.isEmpty()) return
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO units (name) VALUES (?)", arrayOf(cleanUnit))
        db.execSQL(
            "INSERT OR REPLACE INTO items (name, default_unit, rate) VALUES (?, ?, ?)",
            arrayOf(cleanName, cleanUnit, rate)
        )
    }

    fun updateItemRateAndUnit(name: String, newRate: Double, newUnit: String) {
        val cleanName = Formatters.titleCase(name)
        val cleanUnit = Formatters.titleCase(newUnit)
        if (cleanName.isEmpty() || cleanUnit.isEmpty()) return
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO units (name) VALUES (?)", arrayOf(cleanUnit))
        db.rawQuery("SELECT default_unit, COALESCE(rate, 0) FROM items WHERE name = ?", arrayOf(cleanName)).use { c ->
            if (c.moveToFirst()) {
                val oldUnit = c.getString(0) ?: ""
                val oldRate = c.getDouble(1)
                db.execSQL(
                    "UPDATE items SET rate = ?, default_unit = ? WHERE name = ?",
                    arrayOf(newRate, cleanUnit, cleanName)
                )
                db.execSQL("UPDATE inventory SET unit = ? WHERE item = ?", arrayOf(cleanUnit, cleanName))

                val changes = mutableListOf<String>()
                if (oldRate != newRate) {
                    changes.add("Rate: Rs.${Formatters.g(oldRate)} -> Rs.${Formatters.g(newRate)}")
                }
                if (oldUnit != cleanUnit) {
                    changes.add("Unit: $oldUnit -> $cleanUnit")
                }
                if (changes.isNotEmpty()) {
                    val dateStr = Formatters.nowTimestamp()
                    db.execSQL(
                        "INSERT INTO inventory_logs (date, item, change_qty, unit, reason) VALUES (?, ?, ?, ?, ?)",
                        arrayOf(dateStr, cleanName, 0.0, cleanUnit, changes.joinToString(" | "))
                    )
                }
            }
        }
    }

    fun getAllItems(): List<ItemRecord> {
        val list = mutableListOf<ItemRecord>()
        readableDatabase.rawQuery("SELECT name, default_unit, COALESCE(rate, 0) FROM items ORDER BY name ASC", null).use { c ->
            while (c.moveToNext()) {
                list.add(ItemRecord(c.getString(0) ?: "", c.getString(1) ?: "", c.getDouble(2)))
            }
        }
        return list
    }

    fun getItemDetails(name: String): ItemRecord? {
        readableDatabase.rawQuery(
            "SELECT name, default_unit, COALESCE(rate, 0) FROM items WHERE LOWER(name) = LOWER(?)",
            arrayOf(name)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return ItemRecord(c.getString(0) ?: "", c.getString(1) ?: "", c.getDouble(2))
        }
    }

    fun getTop5Items(): List<ItemRecord> {
        val sql = """
            SELECT i.name, i.default_unit, COALESCE(i.rate, 0), COUNT(p.id) as freq
            FROM items i
            LEFT JOIN production p ON i.name = p.item
            GROUP BY i.name
            ORDER BY freq DESC, i.rowid ASC
            LIMIT 5
        """.trimIndent()
        val list = mutableListOf<ItemRecord>()
        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                list.add(ItemRecord(c.getString(0) ?: "", c.getString(1) ?: "", c.getDouble(2)))
            }
        }
        return list
    }

    // ---------------- LOGS & STOCK TRANSACTIONS ----------------
    private fun modifyStock(db: SQLiteDatabase, item: String, delta: Double, unit: String) {
        db.rawQuery("SELECT stock FROM inventory WHERE item = ?", arrayOf(item)).use { c ->
            if (c.moveToFirst()) {
                val newStock = max(0.0, c.getDouble(0) + delta)
                db.execSQL("UPDATE inventory SET stock = ?, unit = ? WHERE item = ?", arrayOf(newStock, unit, item))
            } else {
                db.execSQL(
                    "INSERT INTO inventory (item, stock, unit) VALUES (?, ?, ?)",
                    arrayOf(item, max(0.0, delta), unit)
                )
            }
        }
    }

    fun addProduction(item: String, qty: Double, unit: String) {
        val cleanItem = Formatters.titleCase(item)
        val cleanUnit = Formatters.titleCase(unit)
        if (cleanItem.isEmpty() || cleanUnit.isEmpty()) return
        val dateStr = Formatters.nowTimestamp()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR IGNORE INTO items (name, default_unit, rate) VALUES (?, ?, 0)", arrayOf(cleanItem, cleanUnit))
            db.execSQL(
                "INSERT INTO production (date, item, quantity, unit) VALUES (?, ?, ?, ?)",
                arrayOf(dateStr, cleanItem, qty, cleanUnit)
            )
            modifyStock(db, cleanItem, qty, cleanUnit)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun adjustInventory(item: String, qtyChange: Double, unit: String, reason: String = "Manual Adj") {
        val cleanItem = Formatters.titleCase(item)
        val cleanUnit = Formatters.titleCase(unit)
        if (cleanItem.isEmpty() || cleanUnit.isEmpty()) return
        val dateStr = Formatters.nowTimestamp()
        val cleanReason = reason.ifEmpty { "Manual Adj" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR IGNORE INTO items (name, default_unit, rate) VALUES (?, ?, 0)", arrayOf(cleanItem, cleanUnit))
            db.execSQL(
                "INSERT INTO inventory_logs (date, item, change_qty, unit, reason) VALUES (?, ?, ?, ?, ?)",
                arrayOf(dateStr, cleanItem, qtyChange, cleanUnit, cleanReason)
            )
            modifyStock(db, cleanItem, qtyChange, cleanUnit)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun addSale(customer: String, item: String, qty: Double, unit: String, totalAmount: Double, paymentStatus: String) {
        val cleanItem = Formatters.titleCase(item)
        val cleanUnit = Formatters.titleCase(unit)
        val cleanCust = customer.trim().ifEmpty { "Walk-in Customer" }
        if (cleanItem.isEmpty() || cleanUnit.isEmpty()) return
        val dateStr = Formatters.nowTimestamp()
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                """INSERT INTO sales (date, customer, item, quantity, unit, total_amount, payment_status)
                   VALUES (?, ?, ?, ?, ?, ?, ?)""",
                arrayOf(dateStr, cleanCust, cleanItem, qty, cleanUnit, totalAmount, paymentStatus)
            )
            modifyStock(db, cleanItem, -abs(qty), cleanUnit)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun addPayment(party: String, pType: String, amount: Double, note: String) {
        val dateStr = Formatters.nowTimestamp()
        writableDatabase.execSQL(
            "INSERT INTO payments (date, party_name, type, amount, note) VALUES (?, ?, ?, ?, ?)",
            arrayOf(dateStr, party.trim(), pType, amount, note)
        )
    }

    fun addSalary(staff: String, txType: String, amount: Double) {
        val dateStr = Formatters.nowTimestamp()
        writableDatabase.execSQL(
            "INSERT INTO salary (date, staff_name, tx_type, amount) VALUES (?, ?, ?, ?)",
            arrayOf(dateStr, staff.trim(), txType, amount)
        )
    }

    fun deleteLogEntry(tableName: String, rowId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            when (tableName) {
                "production" -> {
                    db.rawQuery("SELECT item, quantity, unit FROM production WHERE id = ?", arrayOf(rowId.toString())).use { c ->
                        if (c.moveToFirst()) modifyStock(db, c.getString(0), -c.getDouble(1), c.getString(2))
                    }
                    db.execSQL("DELETE FROM production WHERE id = ?", arrayOf(rowId))
                }
                "inventory_logs" -> {
                    db.rawQuery("SELECT item, change_qty, unit FROM inventory_logs WHERE id = ?", arrayOf(rowId.toString())).use { c ->
                        if (c.moveToFirst() && c.getDouble(1) != 0.0) {
                            modifyStock(db, c.getString(0), -c.getDouble(1), c.getString(2))
                        }
                    }
                    db.execSQL("DELETE FROM inventory_logs WHERE id = ?", arrayOf(rowId))
                }
                "sales" -> {
                    db.rawQuery("SELECT item, quantity, unit FROM sales WHERE id = ?", arrayOf(rowId.toString())).use { c ->
                        if (c.moveToFirst()) modifyStock(db, c.getString(0), abs(c.getDouble(1)), c.getString(2))
                    }
                    db.execSQL("DELETE FROM sales WHERE id = ?", arrayOf(rowId))
                }
                "payments" -> db.execSQL("DELETE FROM payments WHERE id = ?", arrayOf(rowId))
                "salary" -> db.execSQL("DELETE FROM salary WHERE id = ?", arrayOf(rowId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---------------- EXPORT ----------------
    fun exportDatabaseToUri(resolver: ContentResolver, destUri: Uri): String {
        val db = writableDatabase
        db.rawQuery("PRAGMA wal_checkpoint(FULL);", null).use { it.moveToFirst() }
        val dbFile: File = context.getDatabasePath(DB_NAME)
        if (!dbFile.exists()) return "Database file not found."
        resolver.openOutputStream(destUri)?.use { out ->
            FileInputStream(dbFile).use { input ->
                input.copyTo(out)
            }
            out.flush()
        } ?: return "Could not open destination file."
        return "Exported SQLite DB (${Formatters.c0(dbFile.length().toDouble())} bytes)."
    }

    fun exportJsonToUri(resolver: ContentResolver, destUri: Uri): String {
        val db = readableDatabase
        val root = JSONObject().apply {
            put("exported_at", Formatters.nowTimestamp())
            put("package", "org.dip.dairy")
        }
        val tablesObj = JSONObject()
        for (tbl in EXPORT_TABLES) {
            val arr = JSONArray()
            db.rawQuery("SELECT * FROM $tbl", null).use { c ->
                val colCount = c.columnCount
                while (c.moveToNext()) {
                    val rowObj = JSONObject()
                    for (idx in 0 until colCount) {
                        val colName = c.getColumnName(idx)
                        when (c.getType(idx)) {
                            android.database.Cursor.FIELD_TYPE_NULL -> rowObj.put(colName, JSONObject.NULL)
                            android.database.Cursor.FIELD_TYPE_INTEGER -> rowObj.put(colName, c.getLong(idx))
                            android.database.Cursor.FIELD_TYPE_FLOAT -> rowObj.put(colName, c.getDouble(idx))
                            android.database.Cursor.FIELD_TYPE_STRING -> rowObj.put(colName, c.getString(idx))
                            else -> rowObj.put(colName, c.getString(idx))
                        }
                    }
                    arr.put(rowObj)
                }
            }
            tablesObj.put(tbl, arr)
        }
        root.put("tables", tablesObj)
        val jsonBytes = root.toString(2).toByteArray(Charsets.UTF_8)
        resolver.openOutputStream(destUri)?.use { out ->
            out.write(jsonBytes)
            out.flush()
        } ?: return "Could not open destination file."
        return "Exported JSON backup (${Formatters.c0(jsonBytes.size.toDouble())} bytes)."
    }

    fun loadDashboardSnapshot(): DashboardSnapshot {
        val db = readableDatabase
        val topItems = getTop5Items()

        val prodRows = mutableListOf<LogRowData>()
        db.rawQuery("SELECT id, date, item, quantity, unit FROM production ORDER BY id DESC LIMIT 100", null).use { c ->
            while (c.moveToNext()) {
                val rid = c.getLong(0)
                val d = c.getString(1) ?: ""
                val i = c.getString(2) ?: ""
                val q = c.getDouble(3)
                val u = c.getString(4) ?: ""
                prodRows.add(
                    LogRowData(
                        displayText = "[$d] +${Formatters.g(q)} $u $i",
                        tableName = "production",
                        rowId = rid,
                        detailText = String.format(Locale.US, "ID: PROD-%04d\nDate: %s\nItem: %s\nQty: +%s %s", rid, d, i, Formatters.g(q), u)
                    )
                )
            }
        }

        val stockRows = mutableListOf<StockRowData>()
        db.rawQuery(
            """SELECT i.name, COALESCE(inv.stock, 0), i.default_unit, COALESCE(i.rate, 0)
               FROM items i LEFT JOIN inventory inv ON i.name = inv.item ORDER BY i.name ASC""",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: ""
                val st = c.getDouble(1)
                val u = c.getString(2) ?: ""
                val rt = c.getDouble(3)
                stockRows.add(StockRowData("$n: ${Formatters.f2(st)} $u @ Rs.${Formatters.g(rt)}", n))
            }
        }

        val invLogRows = mutableListOf<LogRowData>()
        db.rawQuery("SELECT id, date, item, change_qty, unit, reason FROM inventory_logs ORDER BY id DESC LIMIT 100", null).use { c ->
            while (c.moveToNext()) {
                val rid = c.getLong(0)
                val d = c.getString(1) ?: ""
                val i = c.getString(2) ?: ""
                val q = c.getDouble(3)
                val u = c.getString(4) ?: ""
                val r = c.getString(5) ?: ""
                val sign = if (q >= 0.0) "+" else ""
                val disp = if (q != 0.0) "[$d] $i: $sign${Formatters.g(q)} $u ($r)" else "[$d] $i: $r"
                invLogRows.add(
                    LogRowData(
                        displayText = disp,
                        tableName = "inventory_logs",
                        rowId = rid,
                        detailText = String.format(Locale.US, "ID: INV-%04d\nDate: %s\nItem: %s\nChange: %s %s\nReason:\n%s", rid, d, i, Formatters.g(q), u, r)
                    )
                )
            }
        }

        val salesRows = mutableListOf<LogRowData>()
        db.rawQuery("SELECT id, date, customer, item, quantity, unit, total_amount, payment_status FROM sales ORDER BY id DESC LIMIT 100", null).use { c ->
            while (c.moveToNext()) {
                val rid = c.getLong(0)
                val d = c.getString(1) ?: ""
                val cust = c.getString(2) ?: ""
                val i = c.getString(3) ?: ""
                val q = c.getDouble(4)
                val u = c.getString(5) ?: ""
                val amt = c.getDouble(6)
                val st = c.getString(7) ?: ""
                salesRows.add(
                    LogRowData(
                        displayText = "[$d] $cust | ${Formatters.g(q)} $u $i = Rs.${Formatters.g(amt)} ($st)",
                        tableName = "sales",
                        rowId = rid,
                        detailText = String.format(
                            Locale.US,
                            "Receipt: SALE-%04d\nDate: %s\nCustomer: %s\nItem: %s (%s %s)\nTotal: Rs.%s [%s]",
                            rid, d, cust, i, Formatters.g(q), u, Formatters.c2(amt), st
                        )
                    )
                )
            }
        }

        val payRows = mutableListOf<LogRowData>()
        db.rawQuery("SELECT id, date, party_name, type, amount, note FROM payments ORDER BY id DESC LIMIT 100", null).use { c ->
            while (c.moveToNext()) {
                val rid = c.getLong(0)
                val d = c.getString(1) ?: ""
                val p = c.getString(2) ?: ""
                val t = c.getString(3) ?: ""
                val a = c.getDouble(4)
                val n = c.getString(5) ?: ""
                val dir = if (t.contains("Received")) "IN" else "OUT"
                payRows.add(
                    LogRowData(
                        displayText = "[$d] $dir | $p: Rs.${Formatters.g(a)}",
                        tableName = "payments",
                        rowId = rid,
                        detailText = String.format(
                            Locale.US,
                            "Voucher: PAY-%04d\nDate: %s\nType: %s\nParty: %s\nAmount: Rs.%s\nNote:\n%s",
                            rid, d, t, p, Formatters.c2(a), n.ifEmpty { "None" }
                        )
                    )
                )
            }
        }

        val salRows = mutableListOf<LogRowData>()
        db.rawQuery("SELECT id, date, staff_name, tx_type, amount FROM salary ORDER BY id DESC LIMIT 100", null).use { c ->
            while (c.moveToNext()) {
                val rid = c.getLong(0)
                val d = c.getString(1) ?: ""
                val s = c.getString(2) ?: ""
                val t = c.getString(3) ?: ""
                val a = c.getDouble(4)
                salRows.add(
                    LogRowData(
                        displayText = "[$d] $s - $t: Rs.${Formatters.g(a)}",
                        tableName = "salary",
                        rowId = rid,
                        detailText = String.format(
                            Locale.US,
                            "Entry: SAL-%04d\nDate: %s\nEmployee: %s\nType: %s\nAmount: Rs.%s",
                            rid, d, s, t, Formatters.c2(a)
                        )
                    )
                )
            }
        }

        return DashboardSnapshot(
            topItems = topItems,
            productionRows = prodRows,
            stockRows = stockRows,
            inventoryLogRows = invLogRows,
            salesRows = salesRows,
            paymentRows = payRows,
            salaryRows = salRows
        )
    }
}