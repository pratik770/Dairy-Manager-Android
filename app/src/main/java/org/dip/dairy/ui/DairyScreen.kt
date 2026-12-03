package org.dip.dairy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.dip.dairy.data.*

private data class TabSpec(val title: String, val accent: Color, val softBg: Color)

private val TAB_SPECS = listOf(
    TabSpec("Production", Color(0xFF14803D), Color(0xFFEDFCE9)),
    TabSpec("Inventory",  Color(0xFF1C4FD9), Color(0xFFEEF5FF)),
    TabSpec("Ledger",     Color(0xFF0F756E), Color(0xFFEFFCFB)),
    TabSpec("Salary",     Color(0xFFB5540A), Color(0xFFFFFAEB)),
    TabSpec("Sales",      Color(0xFF6E29D9), Color(0xFFF5F2FF)),
    TabSpec("Payments",   Color(0xFF057857), Color(0xFFEDFCF5))
)

@Composable
fun DairyManagerScreen(
    db: DairyDatabase,
    onRequestExport: (kind: String, suggestedName: String, onDone: (String) -> Unit) -> Unit = { _, _, _ -> }
) {
    var activeTab by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf(db.loadDashboardSnapshot()) }
    var ledgerRefreshTick by remember { mutableIntStateOf(0) }
    var exportStatusMsg by remember { mutableStateOf<String?>(null) }

    val selected = remember {
        mutableStateMapOf(
            "prod" to ItemRecord("", "", 0.0),
            "inv" to ItemRecord("", "", 0.0),
            "sale" to ItemRecord("", "", 0.0)
        )
    }
    var selectedStaff by remember { mutableStateOf<EmployeeRecord?>(null) }

    // Production state
    var prodQty by remember { mutableStateOf("") }

    // Inventory state
    var invQty by remember { mutableStateOf("") }
    var invReason by remember { mutableStateOf("") }

    // Ledger state
    var ledModeIndex by remember { mutableIntStateOf(0) }
    var ledSearch by remember { mutableStateOf("") }

    // Salary state
    var salTypeIndex by remember { mutableIntStateOf(0) }
    var salStaffLabel by remember { mutableStateOf("Select / Search Employee...") }
    var salAmount by remember { mutableStateOf("") }
    var salBalanceText by remember { mutableStateOf("Net Payable: Rs.0  (Due: 0 | Adv: 0 | Paid: 0)") }
    var salBaseBtnText by remember { mutableStateOf("Base: Rs.0") }

    // Sales state
    var saleItemBtnText by remember { mutableStateOf("Select Product...") }
    var saleRateBadgeText by remember { mutableStateOf("Rs.0/u") }
    var saleUnitBadgeText by remember { mutableStateOf("Unit: -") }
    var saleCustBtnText by remember { mutableStateOf("Walk-in Customer (Tap to select)") }
    var saleQty by remember { mutableStateOf("") }
    var saleAmount by remember { mutableStateOf("") }
    var saleStatusIndex by remember { mutableIntStateOf(0) }

    // Payments state
    var payTypeIndex by remember { mutableIntStateOf(0) }
    var payParty by remember { mutableStateOf("") }
    var payDueBanner by remember { mutableStateOf("Select or type customer / farmer name") }
    var payAmount by remember { mutableStateOf("") }
    var payNote by remember { mutableStateOf("") }

    // Active modals
    var itemPickerMode by remember { mutableStateOf<String?>(null) }
    var personPickerSpec by remember { mutableStateOf<Pair<String, String>?>(null) }
    var addPersonSpec by remember { mutableStateOf<Pair<String, String>?>(null) }
    var editCustomerUid by remember { mutableStateOf<String?>(null) }
    var editEmpLabel by remember { mutableStateOf<String?>(null) }
    var showAddItemModal by remember { mutableStateOf(false) }
    var editRateItemName by remember { mutableStateOf<String?>(null) }
    var manageUnitsCallback by remember { mutableStateOf<((String?) -> Unit)?>(null) }
    var showManageUnitsModal by remember { mutableStateOf(false) }
    var ledgerDetailPayload by remember { mutableStateOf<List<Any>?>(null) }
    var logDetailPayload by remember { mutableStateOf<LogRowData?>(null) }

    fun updateSalaryBalance(staffLabel: String? = null) {
        val lbl = (staffLabel ?: salStaffLabel).trim()
        if (lbl.isEmpty() || lbl.startsWith("Select /")) {
            salBalanceText = "Net Payable: Rs.0  (Due: 0 | Adv: 0 | Paid: 0)"
            return
        }
        val (due, adv, paid, net) = db.getEmployeeBalance(lbl)
        salBalanceText = "Net Payable: Rs.${Formatters.g(net)}  (Due: ${Formatters.g(due)} | Adv: ${Formatters.g(adv)} | Paid: ${Formatters.g(paid)})"
        val txTypes = listOf("Advance", "Salary Paid", "Monthly Due")
        val txType = txTypes.getOrElse(salTypeIndex) { "Advance" }
        if (txType == "Salary Paid" && net > 0.0) {
            salAmount = Formatters.g(net)
        } else if (txType == "Monthly Due" && (selectedStaff?.baseSalary ?: 0.0) > 0.0) {
            salAmount = Formatters.g(selectedStaff!!.baseSalary)
        }
    }

    fun selectItem(mode: String, itemName: String, defaultUnit: String? = null, rate: Double? = null) {
        if (itemName.isEmpty()) return
        val resolved = if (defaultUnit == null || rate == null) {
            db.getItemDetails(itemName)
        } else {
            ItemRecord(itemName, defaultUnit, rate)
        } ?: return
        selected[mode] = resolved
        if (mode == "sale") {
            saleItemBtnText = "Item: ${resolved.name}"
            saleUnitBadgeText = resolved.defaultUnit.ifEmpty { "-" }
            saleRateBadgeText = "Rs.${Formatters.g(resolved.rate)}/${resolved.defaultUnit.ifEmpty { "-" }}"
            val qtyVal = saleQty.toDoubleOrNull()
            if (qtyVal != null && resolved.rate > 0.0) {
                saleAmount = Formatters.g(qtyVal * resolved.rate)
            }
        }
    }

    fun refreshAll() {
        val snap = db.loadDashboardSnapshot()
        snapshot = snap
        ledgerRefreshTick++
        val topNames = snap.topItems.map { it.name }
        listOf("prod", "inv", "sale").forEach { mode ->
            val cur = selected[mode]?.name ?: ""
            if (snap.topItems.isNotEmpty() && (cur.isEmpty() || db.getItemDetails(cur) == null)) {
                val first = snap.topItems.first()
                selectItem(mode, first.name, first.defaultUnit, first.rate)
            } else if (cur.isNotEmpty()) {
                val fresh = db.getItemDetails(cur)
                if (fresh != null) {
                    selectItem(mode, fresh.name, fresh.defaultUnit, fresh.rate)
                }
            }
            if (mode == "sale" && cur in topNames) {
                val fresh = db.getItemDetails(cur)
                if (fresh != null) {
                    saleRateBadgeText = "Rs.${Formatters.g(fresh.rate)}/${fresh.defaultUnit.ifEmpty { "-" }}"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshAll()
    }

    val currentSpec = TAB_SPECS[activeTab]

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(currentSpec.softBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Two-Row Colored Top Navigation Grid (3 cols x 2 rows)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (rowIdx in 0..1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    for (colIdx in 0..2) {
                        val idx = rowIdx * 3 + colIdx
                        val spec = TAB_SPECS[idx]
                        val isSel = idx == activeTab
                        NavTabButton(
                            text = spec.title,
                            bgColor = if (isSel) spec.accent else Color.White,
                            fgColor = if (isSel) Color.White else spec.accent,
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp),
                            onClick = {
                                activeTab = idx
                                refreshAll()
                            }
                        )
                    }
                }
            }
        }

        // Screen Container
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
        ) {
            when (activeTab) {
                0 -> {
                    val accent = TAB_SPECS[0].accent
                    val curItem = selected["prod"] ?: ItemRecord("", "", 0.0)
                    val unitDisp = curItem.defaultUnit.ifEmpty { "-" }
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel("TOP PRODUCTS:", accent)
                        SegmentBar(
                            items = snapshot.topItems.map { it.name },
                            selectedIndex = snapshot.topItems.indexOfFirst { it.name == curItem.name }.coerceAtLeast(0),
                            accentColor = accent,
                            onSelect = { i ->
                                snapshot.topItems.getOrNull(i)?.let { selectItem("prod", it.name, it.defaultUnit, it.rate) }
                            }
                        )
                        PickerButton(
                            text = if (curItem.name.isEmpty()) "Select Product..." else "Item: ${curItem.name}  (Tap to change)",
                            onClick = { itemPickerMode = "prod" }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StyledField(
                                value = prodQty,
                                onValueChange = { prodQty = it },
                                placeholder = "Produced Qty",
                                numeric = true,
                                modifier = Modifier.weight(1f)
                            )
                            BadgeBox(
                                text = if (curItem.name.isEmpty()) "Unit: -" else unitDisp,
                                bgColor = Color(0xFFDCFCE7),
                                fgColor = Color(0xFF14532D),
                                modifier = Modifier.width(96.dp).height(42.dp)
                            )
                        }
                        ActionButton(
                            text = if (curItem.name.isEmpty()) "+ Log Production" else "+ Log ${curItem.name} Production",
                            bgColor = accent,
                            onClick = {
                                val qty = prodQty.toDoubleOrNull() ?: return@ActionButton
                                if (curItem.name.isEmpty()) return@ActionButton
                                db.addProduction(curItem.name, qty, curItem.defaultUnit)
                                prodQty = ""
                                refreshAll()
                            }
                        )
                        SectionLabel("PRODUCTION LOG (Tap entry for details)", accent)
                        LogList(rows = snapshot.productionRows, onTap = { logDetailPayload = it }, modifier = Modifier.weight(1f))
                    }
                }

                1 -> {
                    val accent = TAB_SPECS[1].accent
                    val curItem = selected["inv"] ?: ItemRecord("", "", 0.0)
                    val unitDisp = curItem.defaultUnit.ifEmpty { "-" }
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton(
                                text = "+ Item",
                                bgColor = Color(0xFF0F756E),
                                height = 38.dp,
                                modifier = Modifier.weight(1f),
                                onClick = { showAddItemModal = true }
                            )
                            ActionButton(
                                text = if (curItem.name.isEmpty()) "Edit Item" else "Rs.${Formatters.g(curItem.rate)}/$unitDisp",
                                bgColor = Color(0xFF1E40AF),
                                height = 38.dp,
                                modifier = Modifier.weight(1f),
                                onClick = { editRateItemName = curItem.name }
                            )
                            ActionButton(
                                text = "Units",
                                bgColor = Color(0xFF0369A1),
                                height = 38.dp,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    manageUnitsCallback = null
                                    showManageUnitsModal = true
                                }
                            )
                        }
                        SegmentBar(
                            items = snapshot.topItems.map { it.name },
                            selectedIndex = snapshot.topItems.indexOfFirst { it.name == curItem.name }.coerceAtLeast(0),
                            accentColor = accent,
                            onSelect = { i ->
                                snapshot.topItems.getOrNull(i)?.let { selectItem("inv", it.name, it.defaultUnit, it.rate) }
                            }
                        )
                        PickerButton(
                            text = if (curItem.name.isEmpty()) "Select Product..." else "Item: ${curItem.name}  (Tap to change)",
                            height = 40.dp,
                            onClick = { itemPickerMode = "inv" }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StyledField(
                                value = invQty,
                                onValueChange = { invQty = it },
                                placeholder = "+Add / -Loss",
                                numeric = true,
                                modifier = Modifier.weight(0.35f)
                            )
                            StyledField(
                                value = invReason,
                                onValueChange = { invReason = it },
                                placeholder = "Reason (Wastage/Opening)",
                                modifier = Modifier.weight(0.45f)
                            )
                            BadgeBox(
                                text = if (curItem.name.isEmpty()) "Unit: -" else unitDisp,
                                bgColor = Color(0xFFDBEAFE),
                                fgColor = Color(0xFF1E3A8A),
                                modifier = Modifier.weight(0.20f).height(42.dp)
                            )
                        }
                        ActionButton(
                            text = if (curItem.name.isEmpty()) "Log Stock Adjustment" else "Adjust ${curItem.name} Stock",
                            bgColor = accent,
                            height = 42.dp,
                            onClick = {
                                val qty = invQty.toDoubleOrNull() ?: return@ActionButton
                                if (curItem.name.isEmpty()) return@ActionButton
                                db.adjustInventory(curItem.name, qty, curItem.defaultUnit, invReason.trim())
                                invQty = ""
                                invReason = ""
                                refreshAll()
                            }
                        )
                        SectionLabel("CURRENT AVAILABLE STOCK (Tap row to edit rate/unit)", accent)
                        StockList(
                            rows = snapshot.stockRows,
                            onTap = { itemNm ->
                                selectItem("inv", itemNm)
                                editRateItemName = itemNm
                            },
                            modifier = Modifier.weight(0.45f)
                        )
                        SectionLabel("INVENTORY ADJUSTMENT LOG (Tap for details)", accent)
                        LogList(
                            rows = snapshot.inventoryLogRows,
                            onTap = { logDetailPayload = it },
                            modifier = Modifier.weight(0.55f)
                        )
                    }
                }

                2 -> {
                    val accent = TAB_SPECS[2].accent
                    val isCust = ledModeIndex == 0
                    val q = ledSearch.trim().lowercase()
                    val custList = remember(snapshot, ledgerRefreshTick) { db.getCustomersWithDues() }
                    val empList = remember(snapshot, ledgerRefreshTick) { db.getEmployeesWithBalances() }

                    val summaryText: String
                    val rows: List<Pair<String, List<Any>>>
                    if (isCust) {
                        val totDue = custList.sumOf { maxOf(0.0, it.netDue) }
                        summaryText = "Customers: ${custList.size}  |  Total Market Due: Rs.${Formatters.c0(totDue)}"
                        rows = custList.filter { r ->
                            q.isEmpty() || r.uniqueId.lowercase().contains(q) || r.name.lowercase().contains(q) ||
                                r.phone.lowercase().contains(q) || r.address.lowercase().contains(q)
                        }.map { r ->
                            val tag = when {
                                r.netDue > 0.0 -> "Due: Rs.${Formatters.g(r.netDue)}"
                                r.netDue < 0.0 -> "Adv: Rs.${Formatters.g(kotlin.math.abs(r.netDue))}"
                                else -> "Clear"
                            }
                            "${r.uniqueId} | ${r.name} — $tag" to listOf("cust", r.uniqueId, r.name, r.phone, r.address)
                        }
                    } else {
                        val totPay = empList.sumOf { maxOf(0.0, it.netPayable) }
                        summaryText = "Staff: ${empList.size}  |  Total Salary Payable: Rs.${Formatters.c0(totPay)}"
                        rows = empList.filter { r ->
                            q.isEmpty() || r.uniqueId.lowercase().contains(q) || r.name.lowercase().contains(q) ||
                                r.phone.lowercase().contains(q) || r.address.lowercase().contains(q)
                        }.map { r ->
                            val tag = when {
                                r.netPayable > 0.0 -> "Payable: Rs.${Formatters.g(r.netPayable)}"
                                r.netPayable < 0.0 -> "Adv: Rs.${Formatters.g(kotlin.math.abs(r.netPayable))}"
                                else -> "Settled"
                            }
                            "${r.uniqueId} | ${r.name} — $tag" to listOf("emp", r.uniqueId, r.name, r.phone, r.address, r.baseSalary)
                        }
                    }

                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SegmentBar(
                            items = listOf("Customers (Dues & Purchases)", "Employees (Salary)"),
                            selectedIndex = ledModeIndex,
                            accentColor = accent,
                            onSelect = { ledModeIndex = it }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StyledField(
                                value = ledSearch,
                                onValueChange = { ledSearch = it },
                                placeholder = "Search Name, ID, Phone, Address...",
                                modifier = Modifier.weight(1f)
                            )
                            ActionButton(
                                text = if (isCust) "+ Cust" else "+ Staff",
                                bgColor = accent,
                                modifier = Modifier.width(84.dp),
                                onClick = { addPersonSpec = (if (isCust) "customer" else "employee") to "ledger" }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ActionButton(
                                text = "Export .DB",
                                bgColor = Color(0xFF0F756E),
                                height = 34.dp,
                                fontSize = 12,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    onRequestExport("db", "dairy_business.db") { msg ->
                                        exportStatusMsg = msg
                                    }
                                }
                            )
                            ActionButton(
                                text = "Export .JSON",
                                bgColor = Color(0xFF1E40AF),
                                height = 34.dp,
                                fontSize = 12,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    onRequestExport("json", "dairy_business_export.json") { msg ->
                                        exportStatusMsg = msg
                                    }
                                }
                            )
                        }
                        exportStatusMsg?.let { msg ->
                            BadgeBox(
                                text = msg,
                                bgColor = Color(0xFFFEF3C7),
                                fgColor = Color(0xFF92400E),
                                modifier = Modifier.fillMaxWidth().height(28.dp),
                                fontSize = 12
                            )
                        }
                        BadgeBox(
                            text = summaryText,
                            bgColor = Color(0xFFCCFBF1),
                            fgColor = Color(0xFF115E59),
                            modifier = Modifier.fillMaxWidth().height(32.dp),
                            fontSize = 12
                        )
                        SectionLabel("TAP ANY PERSON FOR FULL HISTORY & DETAILS", accent)
                        PlainRowList(
                            rows = rows,
                            onTap = { payload -> ledgerDetailPayload = payload },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                3 -> {
                    val accent = TAB_SPECS[3].accent
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SegmentBar(
                            items = listOf("Advance", "Salary Paid", "Monthly Due"),
                            selectedIndex = salTypeIndex,
                            accentColor = accent,
                            onSelect = { idx ->
                                salTypeIndex = idx
                                updateSalaryBalance()
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PickerButton(
                                text = salStaffLabel,
                                modifier = Modifier.weight(1f),
                                onClick = { personPickerSpec = "employee" to "sal" }
                            )
                            ActionButton(
                                text = "+ Staff",
                                bgColor = Color(0xFF0F756E),
                                modifier = Modifier.width(84.dp),
                                onClick = { addPersonSpec = "employee" to "sal" }
                            )
                        }
                        BadgeBox(
                            text = salBalanceText,
                            bgColor = Color(0xFFFEF3C7),
                            fgColor = Color(0xFF92400E),
                            modifier = Modifier.fillMaxWidth().height(32.dp),
                            fontSize = 12
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StyledField(
                                value = salAmount,
                                onValueChange = { salAmount = it },
                                placeholder = "Amount (Rs.)",
                                numeric = true,
                                modifier = Modifier.weight(1f)
                            )
                            ActionButton(
                                text = salBaseBtnText,
                                bgColor = Color(0xFF78350F),
                                modifier = Modifier.width(110.dp),
                                fontSize = 12,
                                onClick = { editEmpLabel = salStaffLabel.trim() }
                            )
                        }
                        ActionButton(
                            text = "Record Salary Entry",
                            bgColor = accent,
                            onClick = {
                                val amt = salAmount.toDoubleOrNull() ?: return@ActionButton
                                val staff = salStaffLabel.trim()
                                if (staff.isEmpty() || staff.startsWith("Select /")) return@ActionButton
                                val txType = listOf("Advance", "Salary Paid", "Monthly Due")[salTypeIndex]
                                db.addSalary(staff, txType, amt)
                                salAmount = ""
                                updateSalaryBalance(staff)
                                refreshAll()
                            }
                        )
                        SectionLabel("SALARY LOG (Tap entry for full balance & details)", accent)
                        LogList(rows = snapshot.salaryRows, onTap = { logDetailPayload = it }, modifier = Modifier.weight(1f))
                    }
                }

                4 -> {
                    val accent = TAB_SPECS[4].accent
                    val curItem = selected["sale"] ?: ItemRecord("", "", 0.0)
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        SegmentBar(
                            items = snapshot.topItems.map { it.name },
                            selectedIndex = snapshot.topItems.indexOfFirst { it.name == curItem.name }.coerceAtLeast(0),
                            accentColor = accent,
                            onSelect = { i ->
                                snapshot.topItems.getOrNull(i)?.let { selectItem("sale", it.name, it.defaultUnit, it.rate) }
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PickerButton(
                                text = saleItemBtnText,
                                height = 40.dp,
                                modifier = Modifier.weight(1f),
                                onClick = { itemPickerMode = "sale" }
                            )
                            BadgeBox(
                                text = saleRateBadgeText,
                                bgColor = Color(0xFFEDE9FE),
                                fgColor = Color(0xFF4C1D95),
                                modifier = Modifier.width(96.dp).height(40.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PickerButton(
                                text = saleCustBtnText,
                                height = 40.dp,
                                modifier = Modifier.weight(1f),
                                onClick = { personPickerSpec = "customer" to "sale" }
                            )
                            ActionButton(
                                text = "+ Cust",
                                bgColor = Color(0xFF0F756E),
                                height = 40.dp,
                                modifier = Modifier.width(80.dp),
                                onClick = { addPersonSpec = "customer" to "sale" }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StyledField(
                                value = saleQty,
                                onValueChange = { newQty ->
                                    saleQty = newQty
                                    val qv = newQty.toDoubleOrNull()
                                    if (qv != null && curItem.rate > 0.0) {
                                        saleAmount = Formatters.g(qv * curItem.rate)
                                    }
                                },
                                placeholder = "Sold Qty",
                                numeric = true,
                                modifier = Modifier.weight(0.36f)
                            )
                            StyledField(
                                value = saleAmount,
                                onValueChange = { saleAmount = it },
                                placeholder = "Total Rs.",
                                numeric = true,
                                modifier = Modifier.weight(0.42f)
                            )
                            BadgeBox(
                                text = saleUnitBadgeText,
                                bgColor = Color(0xFFEDE9FE),
                                fgColor = Color(0xFF4C1D95),
                                modifier = Modifier.weight(0.22f).height(42.dp)
                            )
                        }
                        SegmentBar(
                            items = listOf("Paid (Cash/QR)", "Credit (Due)"),
                            selectedIndex = saleStatusIndex,
                            accentColor = accent,
                            onSelect = { saleStatusIndex = it }
                        )
                        ActionButton(
                            text = if (curItem.name.isEmpty()) "Record Sale (Deducts Stock)" else "Sell ${curItem.name} (Deducts Stock)",
                            bgColor = accent,
                            height = 42.dp,
                            onClick = {
                                if (curItem.name.isEmpty()) return@ActionButton
                                val qty = saleQty.toDoubleOrNull() ?: return@ActionButton
                                val amt = saleAmount.toDoubleOrNull() ?: return@ActionButton
                                val status = if (saleStatusIndex == 0) "Paid" else "Credit"
                                val cust = if (saleCustBtnText.startsWith("Walk-in")) {
                                    "Walk-in Customer"
                                } else {
                                    saleCustBtnText.substringBefore(" (").trim()
                                }
                                db.addSale(cust, curItem.name, qty, curItem.defaultUnit, amt, status)
                                if (cust != "Walk-in Customer") {
                                    val (_, _, netDue) = db.getCustomerBalance(cust)
                                    saleCustBtnText = "$cust (Due: Rs.${Formatters.g(netDue)})"
                                }
                                saleQty = ""
                                saleAmount = ""
                                refreshAll()
                            }
                        )
                        SectionLabel("SALES LOG (Tap entry for details)", accent)
                        LogList(rows = snapshot.salesRows, onTap = { logDetailPayload = it }, modifier = Modifier.weight(1f))
                    }
                }

                5 -> {
                    val accent = TAB_SPECS[5].accent
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SegmentBar(
                            items = listOf("Received (Due Clear)", "Paid (Farmer/Expense)"),
                            selectedIndex = payTypeIndex,
                            accentColor = accent,
                            onSelect = { payTypeIndex = it }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StyledField(
                                value = payParty,
                                onValueChange = { payParty = it },
                                placeholder = "Customer / Party Name...",
                                modifier = Modifier.weight(1f)
                            )
                            ActionButton(
                                text = "Select",
                                bgColor = Color(0xFF0F756E),
                                modifier = Modifier.width(72.dp),
                                onClick = { personPickerSpec = "customer" to "pay" }
                            )
                            ActionButton(
                                text = "+ Cust",
                                bgColor = Color(0xFF14803D),
                                modifier = Modifier.width(72.dp),
                                onClick = { addPersonSpec = "customer" to "pay" }
                            )
                        }
                        BadgeBox(
                            text = payDueBanner,
                            bgColor = Color(0xFFD1FAE5),
                            fgColor = Color(0xFF065F46),
                            modifier = Modifier.fillMaxWidth().height(28.dp),
                            fontSize = 12
                        )
                        StyledField(
                            value = payAmount,
                            onValueChange = { payAmount = it },
                            placeholder = "Amount (Rs.)",
                            numeric = true
                        )
                        StyledField(
                            value = payNote,
                            onValueChange = { payNote = it },
                            placeholder = "Note (Cash / eSewa / Khalti / Bank)"
                        )
                        ActionButton(
                            text = "Save Payment Entry",
                            bgColor = accent,
                            onClick = {
                                val amt = payAmount.toDoubleOrNull() ?: return@ActionButton
                                val party = payParty.trim()
                                if (party.isEmpty()) return@ActionButton
                                val pType = listOf("Received (Due Clear)", "Paid (Farmer/Expense)")[payTypeIndex]
                                db.addPayment(party, pType, amt, payNote.trim())
                                val (_, _, netDue) = db.getCustomerBalance(party)
                                payDueBanner = "$party | Remaining Due: Rs.${Formatters.g(netDue)}"
                                payAmount = ""
                                payNote = ""
                                refreshAll()
                            }
                        )
                        SectionLabel("PAYMENTS LOG (Tap entry for details)", accent)
                        LogList(rows = snapshot.paymentRows, onTap = { logDetailPayload = it }, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }

    // ---------------- MODALS ----------------
    itemPickerMode?.let { mode ->
        val allItems = remember { db.getAllItems() }
        var filter by remember { mutableStateOf("") }
        val filtered = allItems.filter { filter.isBlank() || it.name.contains(filter.trim(), ignoreCase = true) }
        ModalCard(title = "Select Product Item", bgColor = Color(0xFFF7F9FF), onDismiss = { itemPickerMode = null }) {
            StyledField(value = filter, onValueChange = { filter = it }, placeholder = "Filter items...")
            LazyColumn(modifier = Modifier.weight(1f)) {
                itemsIndexed(filtered) { index, item ->
                    ListRowSurface(
                        text = "${item.name} (${item.defaultUnit}) — Rs.${Formatters.g(item.rate)}",
                        index = index,
                        onClick = {
                            selectItem(mode, item.name)
                            itemPickerMode = null
                        }
                    )
                }
            }
            ActionButton(text = "Cancel", bgColor = Color(0xFF475569), onClick = { itemPickerMode = null })
        }
    }

    personPickerSpec?.let { (personType, returnTab) ->
        val isCust = personType == "customer"
        val custRows = remember { if (isCust) db.getCustomersWithDues() else emptyList() }
        val empRows = remember { if (!isCust) db.getEmployeesWithBalances() else emptyList() }
        var filter by remember { mutableStateOf("") }
        val q = filter.trim().lowercase()

        ModalCard(
            title = if (isCust) "Select Customer" else "Select Employee",
            bgColor = if (isCust) Color(0xFFEFFCFB) else Color(0xFFFFFAEB),
            onDismiss = { personPickerSpec = null }
        ) {
            StyledField(value = filter, onValueChange = { filter = it }, placeholder = "Search by Name, ID, or Phone...")
            LazyColumn(modifier = Modifier.weight(1f)) {
                var rowIdx = 0
                if (isCust && returnTab == "sale") {
                    val idx = rowIdx++
                    item {
                        ListRowSurface(
                            text = "Walk-in Customer (No Due Tracking)",
                            index = idx,
                            onClick = {
                                saleCustBtnText = "Walk-in Customer"
                                personPickerSpec = null
                            }
                        )
                    }
                }
                if (isCust) {
                    val matches = custRows.filter {
                        q.isEmpty() || it.uniqueId.lowercase().contains(q) || it.name.lowercase().contains(q) ||
                            it.phone.lowercase().contains(q) || it.address.lowercase().contains(q)
                    }
                    itemsIndexed(matches) { i, rec ->
                        val tag = if (rec.netDue > 0.0) " [Due: Rs.${Formatters.g(rec.netDue)}]" else ""
                        ListRowSurface(
                            text = "${rec.uniqueId} | ${rec.name}$tag",
                            index = rowIdx + i,
                            onClick = {
                                val lbl = "${rec.uniqueId} - ${rec.name}"
                                if (returnTab == "sale") {
                                    val dueTxt = if (rec.netDue > 0.0) "Due: Rs.${Formatters.g(rec.netDue)}" else "No Due"
                                    saleCustBtnText = "$lbl ($dueTxt)"
                                } else if (returnTab == "pay") {
                                    payParty = lbl
                                    payDueBanner = "$lbl | Current Due: Rs.${Formatters.g(rec.netDue)}"
                                    if (payTypeIndex == 0 && rec.netDue > 0.0) {
                                        payAmount = Formatters.g(rec.netDue)
                                    }
                                }
                                personPickerSpec = null
                            }
                        )
                    }
                } else {
                    val matches = empRows.filter {
                        q.isEmpty() || it.uniqueId.lowercase().contains(q) || it.name.lowercase().contains(q) ||
                            it.phone.lowercase().contains(q) || it.address.lowercase().contains(q)
                    }
                    itemsIndexed(matches) { i, rec ->
                        val tag = if (rec.netPayable != 0.0) " [Net: Rs.${Formatters.g(rec.netPayable)}]" else ""
                        ListRowSurface(
                            text = "${rec.uniqueId} | ${rec.name}$tag",
                            index = i,
                            onClick = {
                                val lbl = "${rec.uniqueId} - ${rec.name}"
                                selectedStaff = EmployeeRecord(rec.uniqueId, rec.name, rec.phone, rec.address, rec.baseSalary)
                                salStaffLabel = lbl
                                salBaseBtnText = "Base: Rs.${Formatters.g(rec.baseSalary)}"
                                updateSalaryBalance(lbl)
                                personPickerSpec = null
                            }
                        )
                    }
                }
            }
            ActionButton(text = "Close", bgColor = Color(0xFF475569), onClick = { personPickerSpec = null })
        }
    }

    if (showAddItemModal) {
        var name by remember { mutableStateOf("") }
        var rate by remember { mutableStateOf("") }
        var unit by remember { mutableStateOf("Liters") }
        var unitTick by remember { mutableIntStateOf(0) }
        ModalCard(title = "Add New Item, Unit & Rate", bgColor = Color(0xFFEEF5FF), onDismiss = { showAddItemModal = false }) {
            StyledField(value = name, onValueChange = { name = it }, placeholder = "Product Name (e.g. Khowa, Lassi)")
            StyledField(value = rate, onValueChange = { rate = it }, placeholder = "Selling Rate (Rs. per unit)", numeric = true)
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Unit (Swipe grid for more):", Color(0xFF1C4FD9), modifier = Modifier.weight(1f))
                ActionButton(
                    text = "+ / - Units",
                    bgColor = Color(0xFF0369A1),
                    height = 28.dp,
                    fontSize = 11,
                    modifier = Modifier.width(92.dp),
                    onClick = {
                        manageUnitsCallback = { newU ->
                            unitTick++
                            if (!newU.isNullOrEmpty()) unit = newU
                        }
                        showManageUnitsModal = true
                    }
                )
            }
            StyledField(value = unit, onValueChange = { unit = it }, placeholder = "Unit")
            ScrollableUnitGrid(units = remember(unitTick) { db.getAllUnits() }, onSelectUnit = { unit = it })
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(
                    text = "Save Item",
                    bgColor = Color(0xFF1C4FD9),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val nm = Formatters.titleCase(name)
                        val un = Formatters.titleCase(unit)
                        if (nm.isEmpty() || un.isEmpty()) return@ActionButton
                        val rt = if (rate.trim().isEmpty()) 0.0 else (rate.toDoubleOrNull() ?: return@ActionButton)
                        db.addItem(nm, un, rt)
                        refreshAll()
                        selectItem("inv", nm, un, rt)
                        showAddItemModal = false
                    }
                )
                ActionButton(text = "Cancel", bgColor = Color(0xFF475569), modifier = Modifier.weight(1f), onClick = { showAddItemModal = false })
            }
        }
    }

    editRateItemName?.let { rawName ->
        val details = db.getItemDetails(rawName)
        if (details == null) {
            LaunchedEffect(rawName) {
                editRateItemName = null
                showAddItemModal = true
            }
        } else {
            var rate by remember(details) { mutableStateOf(if (details.rate > 0.0) Formatters.g(details.rate) else "") }
            var unit by remember(details) { mutableStateOf(details.defaultUnit) }
            var unitTick by remember { mutableIntStateOf(0) }
            ModalCard(title = "Edit: ${details.name}", bgColor = Color(0xFFEEF5FF), onDismiss = { editRateItemName = null }) {
                StyledField(value = rate, onValueChange = { rate = it }, placeholder = "New Rate (Rs.)", numeric = true)
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("Unit (Swipe grid for more):", Color(0xFF1C4FD9), modifier = Modifier.weight(1f))
                    ActionButton(
                        text = "+ / - Units",
                        bgColor = Color(0xFF0369A1),
                        height = 28.dp,
                        fontSize = 11,
                        modifier = Modifier.width(92.dp),
                        onClick = {
                            manageUnitsCallback = { newU ->
                                unitTick++
                                if (!newU.isNullOrEmpty()) unit = newU
                            }
                            showManageUnitsModal = true
                        }
                    )
                }
                StyledField(value = unit, onValueChange = { unit = it }, placeholder = "Unit")
                ScrollableUnitGrid(units = remember(unitTick) { db.getAllUnits() }, onSelectUnit = { unit = it })
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton(
                        text = "Save Rate & Unit",
                        bgColor = Color(0xFF1C4FD9),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val un = Formatters.titleCase(unit)
                            if (un.isEmpty()) return@ActionButton
                            val rt = if (rate.trim().isEmpty()) 0.0 else (rate.toDoubleOrNull() ?: return@ActionButton)
                            db.updateItemRateAndUnit(details.name, rt, un)
                            listOf("prod", "inv", "sale").forEach { m ->
                                if ((selected[m]?.name ?: "").equals(details.name, ignoreCase = true)) {
                                    selectItem(m, details.name, un, rt)
                                }
                            }
                            refreshAll()
                            editRateItemName = null
                        }
                    )
                    ActionButton(text = "Cancel", bgColor = Color(0xFF475569), modifier = Modifier.weight(1f), onClick = { editRateItemName = null })
                }
            }
        }
    }

    if (showManageUnitsModal) {
        var newUnit by remember { mutableStateOf("") }
        var unitsList by remember { mutableStateOf(db.getAllUnits()) }
        ModalCard(title = "Manage Units (Add / Remove)", bgColor = Color(0xFFEEF5FF), onDismiss = { showManageUnitsModal = false }) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StyledField(
                    value = newUnit,
                    onValueChange = { newUnit = it },
                    placeholder = "New Unit (e.g. Crate, Tin, Bottle)",
                    modifier = Modifier.weight(1f)
                )
                ActionButton(
                    text = "+ Add",
                    bgColor = Color(0xFF0F756E),
                    modifier = Modifier.width(80.dp),
                    onClick = {
                        val added = db.addUnit(newUnit)
                        if (added != null) {
                            newUnit = ""
                            unitsList = db.getAllUnits()
                            manageUnitsCallback?.invoke(added)
                        }
                    }
                )
            }
            SectionLabel("SAVED UNITS (Tap any unit to delete)", Color(0xFF1C4FD9))
            LazyColumn(modifier = Modifier.weight(1f)) {
                itemsIndexed(unitsList) { idx, u ->
                    ListRowSurface(
                        text = "$u   (Tap to Remove)",
                        index = idx,
                        onClick = {
                            if (unitsList.size > 1) {
                                db.removeUnit(u)
                                unitsList = db.getAllUnits()
                                manageUnitsCallback?.invoke(null)
                            }
                        }
                    )
                }
            }
            ActionButton(text = "Done", bgColor = Color(0xFF475569), onClick = { showManageUnitsModal = false })
        }
    }

    addPersonSpec?.let { (personType, returnTab) ->
        val isCust = personType == "customer"
        val nextUid = remember { db.getNextUid(isCust) }
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("") }
        var addr by remember { mutableStateOf("") }
        var baseSal by remember { mutableStateOf("") }

        ModalCard(
            title = "Add ${if (isCust) "Customer" else "Employee"} ($nextUid)",
            bgColor = if (isCust) Color(0xFFEFFCFB) else Color(0xFFFFFAEB),
            onDismiss = { addPersonSpec = null }
        ) {
            StyledField(value = name, onValueChange = { name = it }, placeholder = "Full Name (Required)")
            StyledField(value = phone, onValueChange = { phone = it }, placeholder = "Phone Number")
            StyledField(value = addr, onValueChange = { addr = it }, placeholder = "Address")
            if (!isCust) {
                StyledField(value = baseSal, onValueChange = { baseSal = it }, placeholder = "Monthly Base Salary Rs. (Optional)", numeric = true)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(
                    text = "Save",
                    bgColor = if (isCust) Color(0xFF0F756E) else Color(0xFFB5540A),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (name.trim().isEmpty()) return@ActionButton
                        if (isCust) {
                            val rec = db.addCustomer(name, phone, addr)
                            if (rec != null) {
                                val lbl = "${rec.uniqueId} - ${rec.name}"
                                if (returnTab == "sale") saleCustBtnText = "$lbl (No Due)"
                                else if (returnTab == "pay") {
                                    payParty = lbl
                                    payDueBanner = "$lbl | Current Due: Rs.0"
                                }
                            }
                        } else {
                            val bs = if (baseSal.trim().isEmpty()) 0.0 else (baseSal.toDoubleOrNull() ?: return@ActionButton)
                            val rec = db.addEmployee(name, phone, addr, bs)
                            if (rec != null) {
                                selectedStaff = rec
                                val lbl = "${rec.uniqueId} - ${rec.name}"
                                salStaffLabel = lbl
                                salBaseBtnText = "Base: Rs.${Formatters.g(bs)}"
                                updateSalaryBalance(lbl)
                            }
                        }
                        ledgerRefreshTick++
                        addPersonSpec = null
                    }
                )
                ActionButton(text = "Cancel", bgColor = Color(0xFF475569), modifier = Modifier.weight(1f), onClick = { addPersonSpec = null })
            }
        }
    }

    editCustomerUid?.let { uid ->
        val cust = remember(uid) { db.getCustomerByUid(uid) }
        if (cust != null) {
            var nm by remember(cust) { mutableStateOf(cust.name) }
            var ph by remember(cust) { mutableStateOf(cust.phone) }
            var ad by remember(cust) { mutableStateOf(cust.address) }
            ModalCard(title = "Edit: ${cust.uniqueId}", bgColor = Color(0xFFEFFCFB), onDismiss = { editCustomerUid = null }) {
                StyledField(value = nm, onValueChange = { nm = it }, placeholder = "Full Name (Required)")
                StyledField(value = ph, onValueChange = { ph = it }, placeholder = "Phone Number")
                StyledField(value = ad, onValueChange = { ad = it }, placeholder = "Address")
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton(
                        text = "Save Info",
                        bgColor = Color(0xFF0F756E),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (nm.trim().isEmpty()) return@ActionButton
                            val updated = db.updateCustomerDetails(cust.uniqueId, nm, ph, ad)
                            if (updated != null) {
                                val newLbl = "${updated.uniqueId} - ${updated.name}"
                                if (saleCustBtnText.startsWith(updated.uniqueId)) {
                                    val (_, _, netDue) = db.getCustomerBalance(newLbl)
                                    val dueTxt = if (netDue > 0.0) "Due: Rs.${Formatters.g(netDue)}" else "No Due"
                                    saleCustBtnText = "$newLbl ($dueTxt)"
                                }
                                if (payParty.startsWith(updated.uniqueId)) {
                                    payParty = newLbl
                                    val (_, _, netDue) = db.getCustomerBalance(newLbl)
                                    payDueBanner = "$newLbl | Current Due: Rs.${Formatters.g(netDue)}"
                                }
                            }
                            ledgerRefreshTick++
                            editCustomerUid = null
                        }
                    )
                    ActionButton(text = "Cancel", bgColor = Color(0xFF475569), modifier = Modifier.weight(1f), onClick = { editCustomerUid = null })
                }
            }
        } else {
            LaunchedEffect(uid) { editCustomerUid = null }
        }
    }

    editEmpLabel?.let { rawLbl ->
        val emp = db.getEmployeeByLabel(rawLbl)
        if (emp == null) {
            LaunchedEffect(rawLbl) {
                editEmpLabel = null
                addPersonSpec = "employee" to "sal"
            }
        } else {
            var ph by remember(emp) { mutableStateOf(emp.phone) }
            var ad by remember(emp) { mutableStateOf(emp.address) }
            var sal by remember(emp) { mutableStateOf(if (emp.baseSalary > 0.0) Formatters.g(emp.baseSalary) else "") }
            ModalCard(title = "Edit: ${emp.uniqueId} - ${emp.name}", bgColor = Color(0xFFFFFAEB), onDismiss = { editEmpLabel = null }) {
                StyledField(value = ph, onValueChange = { ph = it }, placeholder = "Phone Number")
                StyledField(value = ad, onValueChange = { ad = it }, placeholder = "Address")
                StyledField(value = sal, onValueChange = { sal = it }, placeholder = "Monthly Base Salary (Rs.)", numeric = true)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton(
                        text = "Save Info",
                        bgColor = Color(0xFFB5540A),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val nb = if (sal.trim().isEmpty()) 0.0 else (sal.toDoubleOrNull() ?: return@ActionButton)
                            db.updateEmployeeDetails(emp.uniqueId, ph, ad, nb)
                            selectedStaff = EmployeeRecord(emp.uniqueId, emp.name, ph.trim(), Formatters.titleCase(ad), nb)
                            if (salStaffLabel.startsWith(emp.uniqueId)) {
                                salBaseBtnText = "Base: Rs.${Formatters.g(nb)}"
                                updateSalaryBalance("${emp.uniqueId} - ${emp.name}")
                            }
                            ledgerRefreshTick++
                            editEmpLabel = null
                        }
                    )
                    ActionButton(text = "Cancel", bgColor = Color(0xFF475569), modifier = Modifier.weight(1f), onClick = { editEmpLabel = null })
                }
            }
        }
    }

    ledgerDetailPayload?.let { payload ->
        if (payload.isNotEmpty() && payload[0] == "cust") {
            val uid = payload[1] as String
            val freshCust = remember(uid, ledgerRefreshTick) { db.getCustomerByUid(uid) }
            val name = freshCust?.name ?: (payload[2] as String)
            val phone = freshCust?.phone ?: (payload[3] as String)
            val addr = freshCust?.address ?: (payload[4] as String)
            val hist = remember(uid, name, ledgerRefreshTick) { db.getCustomerFullHistory(uid, name) }
            ModalCard(title = "$uid - $name", bgColor = Color(0xFFEFFCFB), onDismiss = { ledgerDetailPayload = null }) {
                Text(
                    text = "Phone: ${phone.ifEmpty { "-" }}  |  Address: ${addr.ifEmpty { "-" }}\n" +
                        "Total Purchases: Rs.${Formatters.c0(hist.totalPurchases)} (Credit: Rs.${Formatters.c0(hist.creditSales)})\n" +
                        "Total Paid: Rs.${Formatters.c0(hist.totalPaid)}  |  Net Due: Rs.${Formatters.c0(hist.netDue)}",
                    color = Color(0xFF0F172A),
                    fontSize = 13.sp
                )
                val lines = hist.lines.ifEmpty { listOf("No purchases or payments yet.") }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    itemsIndexed(lines) { i, line -> ListRowSurface(text = line, index = i, onClick = null) }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton(
                        text = "Edit Info",
                        bgColor = Color(0xFF0F756E),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            ledgerDetailPayload = null
                            editCustomerUid = uid
                        }
                    )
                    ActionButton(text = "Close", bgColor = Color(0xFF475569), modifier = Modifier.weight(1f), onClick = { ledgerDetailPayload = null })
                }
            }
        } else if (payload.isNotEmpty() && payload[0] == "emp") {
            val uid = payload[1] as String
            val name = payload[2] as String
            val phone = payload[3] as String
            val baseSal = payload[5] as Double
            val hist = remember { db.getEmployeeFullHistory(uid, name) }
            ModalCard(title = "$uid - $name", bgColor = Color(0xFFFFFAEB), onDismiss = { ledgerDetailPayload = null }) {
                Text(
                    text = "Phone: ${phone.ifEmpty { "-" }}  |  Base Salary: Rs.${Formatters.c0(baseSal)}\n" +
                        "Due: Rs.${Formatters.c0(hist.due)} | Adv: Rs.${Formatters.c0(hist.advance)} | Paid: Rs.${Formatters.c0(hist.paid)}\n" +
                        "Net Salary Payable: Rs.${Formatters.c0(hist.netPayable)}",
                    color = Color(0xFF0F172A),
                    fontSize = 13.sp
                )
                val lines = hist.lines.ifEmpty { listOf("No salary entries yet.") }
                LazyColumn(modifier = Modifier.weight(1f)) {
                    itemsIndexed(lines) { i, line -> ListRowSurface(text = line, index = i, onClick = null) }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton(
                        text = "Edit Info / Base",
                        bgColor = Color(0xFFB5540A),
                        modifier = Modifier.weight(1f),
                        onClick = {
                            ledgerDetailPayload = null
                            editEmpLabel = "$uid - $name"
                        }
                    )
                    ActionButton(text = "Close", bgColor = Color(0xFF475569), modifier = Modifier.weight(1f), onClick = { ledgerDetailPayload = null })
                }
            }
        }
    }

    logDetailPayload?.let { row ->
        ModalCard(title = "Entry Details", bgColor = Color(0xFFF7F9FF), onDismiss = { logDetailPayload = null }) {
            Text(text = row.detailText, color = Color(0xFF0F172A), fontSize = 14.sp, modifier = Modifier.weight(1f))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(
                    text = "Delete Entry",
                    bgColor = Color(0xFFDC2626),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        db.deleteLogEntry(row.tableName, row.rowId)
                        refreshAll()
                        logDetailPayload = null
                    }
                )
                ActionButton(text = "Close", bgColor = Color(0xFF475569), modifier = Modifier.weight(1f), onClick = { logDetailPayload = null })
            }
        }
    }
}

// ---------------- REUSABLE UI WIDGETS ----------------
@Composable
private fun SectionLabel(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = color,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
private fun NavTabButton(text: String, bgColor: Color, fgColor: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp)
    ) {
        Text(text = text, color = fgColor, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun ActionButton(
    text: String,
    bgColor: Color,
    fgColor: Color = Color.White,
    height: Dp = 44.dp,
    fontSize: Int = 13,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp)
    ) {
        Text(
            text = text,
            color = fgColor,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PickerButton(
    text: String,
    height: Dp = 42.dp,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
    ) {
        Text(text = text, color = Color(0xFF0F172A), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BadgeBox(
    text: String,
    bgColor: Color,
    fgColor: Color,
    modifier: Modifier = Modifier,
    fontSize: Int = 13
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .padding(horizontal = 6.dp)
    ) {
        Text(
            text = text,
            color = fgColor,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StyledField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    numeric: Boolean = false,
    modifier: Modifier = Modifier.fillMaxWidth()
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        placeholder = { Text(placeholder, color = Color(0xFF8C99AB), fontSize = 13.sp) },
        textStyle = LocalTextStyle.current.copy(color = Color(0xFF0F172A), fontSize = 14.sp),
        keyboardOptions = if (numeric) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
        shape = RoundedCornerShape(8.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedBorderColor = Color(0xFF14803D),
            unfocusedBorderColor = Color(0xFFCBD5E1),
            cursorColor = Color(0xFF14803D)
        ),
        modifier = modifier.heightIn(min = 42.dp)
    )
}

@Composable
private fun SegmentBar(items: List<String>, selectedIndex: Int, accentColor: Color, onSelect: (Int) -> Unit) {
    if (items.isEmpty()) return
    Row(modifier = Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { idx, title ->
            val sel = idx == selectedIndex
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (sel) accentColor else Color(0xFFE8EDF5))
                    .clickable { onSelect(idx) }
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = title,
                    color = if (sel) Color.White else Color(0xFF334155),
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ScrollableUnitGrid(units: List<String>, onSelectUnit: (String) -> Unit) {
    val topRow = units.filterIndexed { idx, _ -> idx % 2 == 0 }
    val botRow = units.filterIndexed { idx, _ -> idx % 2 == 1 }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(84.dp)
            .horizontalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf(topRow, botRow).forEach { rowUnits ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowUnits.forEach { u ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .width(104.dp)
                            .height(36.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0xFFDBEAFE))
                            .clickable { onSelectUnit(u) }
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(text = u, color = Color(0xFF1E3A8A), fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ListRowSurface(text: String, index: Int, onClick: (() -> Unit)?) {
    val bg = if (index % 2 == 0) Color(0xFFFAFCFF) else Color(0xFFF0F5FC)
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp)
    ) {
        Text(text = text, color = Color(0xFF141C2E), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LogList(rows: List<LogRowData>, onTap: (LogRowData) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))) {
        itemsIndexed(rows) { idx, row ->
            ListRowSurface(text = row.displayText, index = idx, onClick = { onTap(row) })
        }
    }
}

@Composable
private fun StockList(rows: List<StockRowData>, onTap: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))) {
        itemsIndexed(rows) { idx, row ->
            ListRowSurface(text = row.displayText, index = idx, onClick = { onTap(row.itemName) })
        }
    }
}

@Composable
private fun PlainRowList(rows: List<Pair<String, List<Any>>>, onTap: (List<Any>) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))) {
        itemsIndexed(rows) { idx, (label, payload) ->
            ListRowSurface(text = label, index = idx, onClick = { onTap(payload) })
        }
    }
}

@Composable
private fun ModalCard(
    title: String,
    bgColor: Color,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 260.dp, max = 500.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bgColor)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(text = title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFF0F172A))
            content()
        }
    }
}