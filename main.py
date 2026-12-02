import os
import sqlite3
from datetime import datetime

from kivy.app import App
from kivy.clock import Clock
from kivy.core.window import Window
from kivy.metrics import dp, sp
from kivy.properties import StringProperty, ObjectProperty
from kivy.uix.boxlayout import BoxLayout
from kivy.uix.button import Button
from kivy.uix.gridlayout import GridLayout
from kivy.uix.label import Label
from kivy.uix.modalview import ModalView
from kivy.uix.recycleboxlayout import RecycleBoxLayout
from kivy.uix.recycleview import RecycleView
from kivy.uix.recycleview.views import RecycleDataViewBehavior
from kivy.uix.scrollview import ScrollView
from kivy.uix.spinner import Spinner
from kivy.uix.textinput import TextInput
from kivy.graphics import Color, RoundedRectangle

Window.softinput_mode = "below_target"

DEFAULT_UNITS = ["Liters", "Kg", "Packets", "Bags", "Grams", "Ml"]

DEFAULT_DAIRY_ITEMS = [
    ("Milk", "Liters", 0.0),
    ("Ghee", "Kg", 0.0),
    ("Butter", "Kg", 0.0),
    ("Yogurt", "Liters", 0.0),
    ("Paneer", "Kg", 0.0),
    ("Churpi", "Kg", 0.0),
]

TAB_SPECS = [
    ("Production", (0.08, 0.50, 0.24, 1), (0.93, 0.99, 0.96, 1)),
    ("Inventory",  (0.11, 0.31, 0.85, 1), (0.94, 0.96, 1.00, 1)),
    ("Ledger",     (0.06, 0.46, 0.43, 1), (0.94, 0.99, 0.98, 1)),
    ("Salary",     (0.71, 0.33, 0.04, 1), (1.00, 0.98, 0.92, 1)),
    ("Sales",      (0.43, 0.16, 0.85, 1), (0.96, 0.95, 1.00, 1)),
    ("Payments",   (0.02, 0.47, 0.34, 1), (0.93, 0.99, 0.96, 1)),
]


# ==============================================================================
# 1. OPTIMIZED SQLITE DATABASE LAYER (WAL MODE + INDEXED SINGLE-PASS QUERIES)
# ==============================================================================
class Database:
    def __init__(self, db_path):
        self.conn = sqlite3.connect(db_path, check_same_thread=False)
        self.conn.execute("PRAGMA journal_mode=WAL;")
        self.conn.execute("PRAGMA synchronous=NORMAL;")
        self.create_tables()

    def create_tables(self):
        c = self.conn.cursor()
        c.execute("CREATE TABLE IF NOT EXISTS units (name TEXT PRIMARY KEY)")
        c.execute("SELECT COUNT(*) FROM units")
        if c.fetchone()[0] == 0:
            c.executemany("INSERT OR IGNORE INTO units (name) VALUES (?)", [(u,) for u in DEFAULT_UNITS])

        c.execute('''CREATE TABLE IF NOT EXISTS items (
                        name TEXT PRIMARY KEY,
                        default_unit TEXT,
                        rate REAL DEFAULT 0
                    )''')
        c.execute("PRAGMA table_info(items)")
        if "rate" not in [row[1] for row in c.fetchall()]:
            c.execute("ALTER TABLE items ADD COLUMN rate REAL DEFAULT 0")

        c.execute("SELECT COUNT(*) FROM items")
        if c.fetchone()[0] == 0:
            c.executemany("INSERT OR IGNORE INTO items (name, default_unit, rate) VALUES (?, ?, ?)", DEFAULT_DAIRY_ITEMS)

        c.execute('''CREATE TABLE IF NOT EXISTS customers (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        unique_id TEXT UNIQUE,
                        name TEXT,
                        phone TEXT,
                        address TEXT
                    )''')

        c.execute('''CREATE TABLE IF NOT EXISTS employees (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        unique_id TEXT UNIQUE,
                        name TEXT,
                        phone TEXT,
                        address TEXT,
                        base_salary REAL DEFAULT 0
                    )''')
        c.execute("PRAGMA table_info(employees)")
        if "base_salary" not in [row[1] for row in c.fetchall()]:
            c.execute("ALTER TABLE employees ADD COLUMN base_salary REAL DEFAULT 0")

        c.execute('''CREATE TABLE IF NOT EXISTS production (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        date TEXT,
                        item TEXT,
                        quantity REAL,
                        unit TEXT
                    )''')
        c.execute('''CREATE TABLE IF NOT EXISTS inventory (
                        item TEXT PRIMARY KEY,
                        stock REAL,
                        unit TEXT
                    )''')
        c.execute('''CREATE TABLE IF NOT EXISTS inventory_logs (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        date TEXT,
                        item TEXT,
                        change_qty REAL,
                        unit TEXT,
                        reason TEXT
                    )''')
        c.execute('''CREATE TABLE IF NOT EXISTS sales (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        date TEXT,
                        customer TEXT,
                        item TEXT,
                        quantity REAL,
                        unit TEXT,
                        total_amount REAL,
                        payment_status TEXT
                    )''')
        c.execute('''CREATE TABLE IF NOT EXISTS payments (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        date TEXT,
                        party_name TEXT,
                        type TEXT,
                        amount REAL,
                        note TEXT
                    )''')
        c.execute('''CREATE TABLE IF NOT EXISTS salary (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        date TEXT,
                        staff_name TEXT,
                        tx_type TEXT,
                        amount REAL
                    )''')

        # Performance indexes for instant ledger & balance lookups
        c.execute("CREATE INDEX IF NOT EXISTS idx_sales_cust ON sales(customer, payment_status)")
        c.execute("CREATE INDEX IF NOT EXISTS idx_pay_party ON payments(party_name, type)")
        c.execute("CREATE INDEX IF NOT EXISTS idx_sal_staff ON salary(staff_name, tx_type)")
        self.conn.commit()

    # ---------------- UNITS ----------------
    def get_all_units(self):
        c = self.conn.cursor()
        c.execute("SELECT name FROM units ORDER BY rowid ASC")
        rows = [r[0] for r in c.fetchall()]
        return rows if rows else list(DEFAULT_UNITS)

    def add_unit(self, unit_name):
        clean_unit = unit_name.strip().title()
        if not clean_unit:
            return None
        c = self.conn.cursor()
        c.execute("INSERT OR IGNORE INTO units (name) VALUES (?)", (clean_unit,))
        self.conn.commit()
        return clean_unit

    def remove_unit(self, unit_name):
        clean_unit = unit_name.strip().title()
        if not clean_unit:
            return
        c = self.conn.cursor()
        c.execute("DELETE FROM units WHERE LOWER(name) = LOWER(?)", (clean_unit,))
        self.conn.commit()

    # ---------------- CUSTOMERS & EMPLOYEES ----------------
    def get_next_uid(self, is_customer):
        c = self.conn.cursor()
        tbl = "customers" if is_customer else "employees"
        prefix = "CUST" if is_customer else "EMP"
        c.execute(f"SELECT COALESCE(MAX(id), 0) + 1 FROM {tbl}")
        return f"{prefix}-{c.fetchone()[0]:03d}"

    def add_customer(self, name, phone="", address=""):
        clean_name = name.strip().title()
        if not clean_name:
            return None
        c = self.conn.cursor()
        c.execute("INSERT INTO customers (name, phone, address) VALUES (?, ?, ?)",
                  (clean_name, phone.strip(), address.strip().title()))
        row_id = c.lastrowid
        uid = f"CUST-{row_id:03d}"
        c.execute("UPDATE customers SET unique_id = ? WHERE id = ?", (uid, row_id))
        self.conn.commit()
        return (uid, clean_name, phone.strip(), address.strip().title())

    def update_customer_details(self, uid, phone, address):
        c = self.conn.cursor()
        c.execute("UPDATE customers SET phone = ?, address = ? WHERE unique_id = ?",
                  (phone.strip(), address.strip().title(), uid))
        self.conn.commit()

    def get_customers_with_dues(self):
        """Single-pass query returning (uid, name, phone, address, net_due) for all customers."""
        c = self.conn.cursor()
        c.execute('''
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
        ''')
        return c.fetchall()

    def get_customer_by_label(self, label):
        c = self.conn.cursor()
        if label.startswith("CUST-"):
            uid = label.split(" - ")[0].strip()
            c.execute("SELECT unique_id, name, phone, address FROM customers WHERE unique_id = ?", (uid,))
            return c.fetchone()
        c.execute("SELECT unique_id, name, phone, address FROM customers WHERE LOWER(name) = LOWER(?)", (label.strip(),))
        return c.fetchone()

    def get_customer_balance(self, label):
        clean_lbl = label.strip()
        if not clean_lbl or clean_lbl.lower() == "walk-in customer":
            return (0.0, 0.0, 0.0)
        c = self.conn.cursor()
        uid_prefix = clean_lbl.split(" - ")[0].strip() if clean_lbl.startswith("CUST-") else None
        if uid_prefix:
            c.execute('''SELECT COALESCE(SUM(total_amount), 0) FROM sales
                         WHERE payment_status = 'Credit'
                         AND (customer = ? OR customer LIKE ?)''', (clean_lbl, f"{uid_prefix} - %"))
            credit_total = float(c.fetchone()[0])
            c.execute('''SELECT COALESCE(SUM(amount), 0) FROM payments
                         WHERE type LIKE 'Received%'
                         AND (party_name = ? OR party_name LIKE ?)''', (clean_lbl, f"{uid_prefix} - %"))
            received_total = float(c.fetchone()[0])
        else:
            c.execute('''SELECT COALESCE(SUM(total_amount), 0) FROM sales
                         WHERE payment_status = 'Credit' AND LOWER(customer) = LOWER(?)''', (clean_lbl,))
            credit_total = float(c.fetchone()[0])
            c.execute('''SELECT COALESCE(SUM(amount), 0) FROM payments
                         WHERE type LIKE 'Received%' AND LOWER(party_name) = LOWER(?)''', (clean_lbl,))
            received_total = float(c.fetchone()[0])
        return (credit_total, received_total, credit_total - received_total)

    def get_customer_full_history(self, uid, name):
        c = self.conn.cursor()
        full_lbl = f"{uid} - {name}"
        c.execute('''SELECT id, date, item, quantity, unit, total_amount, payment_status
                     FROM sales
                     WHERE customer = ? OR customer LIKE ? OR LOWER(customer) = LOWER(?)
                     ORDER BY id DESC''', (full_lbl, f"{uid} - %", name))
        sales_rows = c.fetchall()

        c.execute('''SELECT id, date, type, amount, note
                     FROM payments
                     WHERE party_name = ? OR party_name LIKE ? OR LOWER(party_name) = LOWER(?)
                     ORDER BY id DESC''', (full_lbl, f"{uid} - %", name))
        pay_rows = c.fetchall()

        total_purchases = sum(float(r[5]) for r in sales_rows)
        credit_sales = sum(float(r[5]) for r in sales_rows if r[6] == "Credit")
        total_paid = sum(float(r[3]) for r in pay_rows if r[2].startswith("Received"))
        net_due = credit_sales - total_paid

        combined = []
        for _, dt, item, qty, unit, amt, status in sales_rows:
            combined.append((dt, f"[{dt}] BUY | {qty:g} {unit} {item} = Rs.{amt:g} ({status})"))
        for _, dt, ptype, amt, note in pay_rows:
            tag = "PAID DUE" if ptype.startswith("Received") else "REFUND/OUT"
            note_str = f" ({note})" if note else ""
            combined.append((dt, f"[{dt}] {tag} | Rs.{amt:g}{note_str}"))

        combined.sort(key=lambda x: x[0], reverse=True)
        return (total_purchases, credit_sales, total_paid, net_due, [row[1] for row in combined])

    def add_employee(self, name, phone="", address="", base_salary=0.0):
        clean_name = name.strip().title()
        if not clean_name:
            return None
        c = self.conn.cursor()
        c.execute("INSERT INTO employees (name, phone, address, base_salary) VALUES (?, ?, ?, ?)",
                  (clean_name, phone.strip(), address.strip().title(), float(base_salary)))
        row_id = c.lastrowid
        uid = f"EMP-{row_id:03d}"
        c.execute("UPDATE employees SET unique_id = ? WHERE id = ?", (uid, row_id))
        self.conn.commit()
        return (uid, clean_name, phone.strip(), address.strip().title(), float(base_salary))

    def update_employee_details(self, uid, phone, address, base_salary):
        c = self.conn.cursor()
        c.execute("UPDATE employees SET phone = ?, address = ?, base_salary = ? WHERE unique_id = ?",
                  (phone.strip(), address.strip().title(), float(base_salary), uid))
        self.conn.commit()

    def get_employees_with_balances(self):
        """Single-pass query returning (uid, name, phone, address, base_salary, net_payable)."""
        c = self.conn.cursor()
        c.execute('''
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
        ''')
        return c.fetchall()

    def get_employee_by_label(self, label):
        c = self.conn.cursor()
        if label.startswith("EMP-"):
            uid = label.split(" - ")[0].strip()
            c.execute("SELECT unique_id, name, phone, address, COALESCE(base_salary, 0) FROM employees WHERE unique_id = ?", (uid,))
            return c.fetchone()
        c.execute("SELECT unique_id, name, phone, address, COALESCE(base_salary, 0) FROM employees WHERE LOWER(name) = LOWER(?)", (label.strip(),))
        return c.fetchone()

    def get_employee_balance(self, label):
        clean_lbl = label.strip()
        if not clean_lbl:
            return (0.0, 0.0, 0.0, 0.0)
        c = self.conn.cursor()
        uid_prefix = clean_lbl.split(" - ")[0].strip() if clean_lbl.startswith("EMP-") else None
        if uid_prefix:
            c.execute('''SELECT tx_type, COALESCE(SUM(amount), 0) FROM salary
                         WHERE staff_name = ? OR staff_name LIKE ?
                         GROUP BY tx_type''', (clean_lbl, f"{uid_prefix} - %"))
        else:
            c.execute('''SELECT tx_type, COALESCE(SUM(amount), 0) FROM salary
                         WHERE LOWER(staff_name) = LOWER(?)
                         GROUP BY tx_type''', (clean_lbl,))

        totals = {"Monthly Due": 0.0, "Advance": 0.0, "Salary Paid": 0.0}
        for tx_type, amt in c.fetchall():
            if tx_type in totals:
                totals[tx_type] = float(amt)

        due = totals["Monthly Due"]
        adv = totals["Advance"]
        paid = totals["Salary Paid"]
        return (due, adv, paid, due - adv - paid)

    def get_employee_full_history(self, uid, name):
        c = self.conn.cursor()
        full_lbl = f"{uid} - {name}"
        c.execute('''SELECT id, date, tx_type, amount FROM salary
                     WHERE staff_name = ? OR staff_name LIKE ? OR LOWER(staff_name) = LOWER(?)
                     ORDER BY id DESC''', (full_lbl, f"{uid} - %", name))
        rows = c.fetchall()
        due, adv, paid, net_pay = self.get_employee_balance(full_lbl)
        lines = [f"[{dt}] {tx_type}: Rs.{amt:g}" for _, dt, tx_type, amt in rows]
        return (due, adv, paid, net_pay, lines)

    # ---------------- ITEMS & RATES ----------------
    def add_item(self, name, default_unit, rate=0.0):
        clean_name = name.strip().title()
        clean_unit = default_unit.strip().title()
        if not clean_name or not clean_unit:
            return
        c = self.conn.cursor()
        c.execute("INSERT OR IGNORE INTO units (name) VALUES (?)", (clean_unit,))
        c.execute("INSERT OR REPLACE INTO items (name, default_unit, rate) VALUES (?, ?, ?)",
                  (clean_name, clean_unit, float(rate)))
        self.conn.commit()

    def update_item_rate_and_unit(self, name, new_rate, new_unit):
        clean_name = name.strip().title()
        clean_unit = new_unit.strip().title()
        if not clean_name or not clean_unit:
            return
        c = self.conn.cursor()
        c.execute("INSERT OR IGNORE INTO units (name) VALUES (?)", (clean_unit,))
        c.execute("SELECT default_unit, COALESCE(rate, 0) FROM items WHERE name = ?", (clean_name,))
        row = c.fetchone()
        if row:
            old_unit, old_rate = row
            new_rate_val = float(new_rate)
            c.execute("UPDATE items SET rate = ?, default_unit = ? WHERE name = ?",
                      (new_rate_val, clean_unit, clean_name))
            c.execute("UPDATE inventory SET unit = ? WHERE item = ?", (clean_unit, clean_name))

            changes = []
            if old_rate != new_rate_val:
                changes.append(f"Rate: Rs.{old_rate:g} -> Rs.{new_rate_val:g}")
            if old_unit != clean_unit:
                changes.append(f"Unit: {old_unit} -> {clean_unit}")

            if changes:
                date_str = datetime.now().strftime("%Y-%m-%d %H:%M")
                c.execute("INSERT INTO inventory_logs (date, item, change_qty, unit, reason) VALUES (?, ?, ?, ?, ?)",
                          (date_str, clean_name, 0.0, clean_unit, " | ".join(changes)))
            self.conn.commit()

    def get_all_items(self):
        c = self.conn.cursor()
        c.execute("SELECT name, default_unit, COALESCE(rate, 0) FROM items ORDER BY name ASC")
        return c.fetchall()

    def get_item_details(self, name):
        c = self.conn.cursor()
        c.execute("SELECT name, default_unit, COALESCE(rate, 0) FROM items WHERE LOWER(name) = LOWER(?)", (name,))
        return c.fetchone()

    def get_top_5_items(self):
        c = self.conn.cursor()
        c.execute('''SELECT i.name, i.default_unit, COALESCE(i.rate, 0), COUNT(p.id) as freq
                     FROM items i
                     LEFT JOIN production p ON i.name = p.item
                     GROUP BY i.name
                     ORDER BY freq DESC, i.rowid ASC
                     LIMIT 5''')
        return [(r[0], r[1], r[2]) for r in c.fetchall()]

    # ---------------- LOGS & STOCK TRANSACTIONS ----------------
    def add_production(self, item, qty, unit):
        clean_item = item.strip().title()
        clean_unit = unit.strip().title()
        if not clean_item or not clean_unit:
            return
        date_str = datetime.now().strftime("%Y-%m-%d %H:%M")
        c = self.conn.cursor()
        c.execute("INSERT OR IGNORE INTO items (name, default_unit, rate) VALUES (?, ?, 0)", (clean_item, clean_unit))
        c.execute("INSERT INTO production (date, item, quantity, unit) VALUES (?, ?, ?, ?)",
                  (date_str, clean_item, qty, clean_unit))
        self._modify_stock(c, clean_item, qty, clean_unit)
        self.conn.commit()

    def adjust_inventory(self, item, qty_change, unit, reason="Manual Adj"):
        clean_item = item.strip().title()
        clean_unit = unit.strip().title()
        if not clean_item or not clean_unit:
            return
        date_str = datetime.now().strftime("%Y-%m-%d %H:%M")
        c = self.conn.cursor()
        c.execute("INSERT OR IGNORE INTO items (name, default_unit, rate) VALUES (?, ?, 0)", (clean_item, clean_unit))
        c.execute("INSERT INTO inventory_logs (date, item, change_qty, unit, reason) VALUES (?, ?, ?, ?, ?)",
                  (date_str, clean_item, qty_change, clean_unit, reason or "Manual Adj"))
        self._modify_stock(c, clean_item, qty_change, clean_unit)
        self.conn.commit()

    def add_sale(self, customer, item, qty, unit, total_amount, payment_status):
        clean_item = item.strip().title()
        clean_unit = unit.strip().title()
        clean_cust = customer.strip() or "Walk-in Customer"
        if not clean_item or not clean_unit:
            return
        date_str = datetime.now().strftime("%Y-%m-%d %H:%M")
        c = self.conn.cursor()
        c.execute('''INSERT INTO sales (date, customer, item, quantity, unit, total_amount, payment_status)
                     VALUES (?, ?, ?, ?, ?, ?, ?)''',
                  (date_str, clean_cust, clean_item, qty, clean_unit, total_amount, payment_status))
        self._modify_stock(c, clean_item, -abs(qty), clean_unit)
        self.conn.commit()

    def _modify_stock(self, cursor, item, delta, unit):
        cursor.execute("SELECT stock FROM inventory WHERE item = ?", (item,))
        row = cursor.fetchone()
        if row:
            new_stock = max(0.0, row[0] + delta)
            cursor.execute("UPDATE inventory SET stock = ?, unit = ? WHERE item = ?",
                           (new_stock, unit, item))
        else:
            cursor.execute("INSERT INTO inventory (item, stock, unit) VALUES (?, ?, ?)",
                           (item, max(0.0, delta), unit))

    def add_payment(self, party, p_type, amount, note):
        date_str = datetime.now().strftime("%Y-%m-%d %H:%M")
        c = self.conn.cursor()
        c.execute("INSERT INTO payments (date, party_name, type, amount, note) VALUES (?, ?, ?, ?, ?)",
                  (date_str, party.strip(), p_type, amount, note))
        self.conn.commit()

    def add_salary(self, staff, tx_type, amount):
        date_str = datetime.now().strftime("%Y-%m-%d %H:%M")
        c = self.conn.cursor()
        c.execute("INSERT INTO salary (date, staff_name, tx_type, amount) VALUES (?, ?, ?, ?)",
                  (date_str, staff.strip(), tx_type, amount))
        self.conn.commit()

    def delete_log_entry(self, table_name, row_id):
        c = self.conn.cursor()
        if table_name == "production":
            c.execute("SELECT item, quantity, unit FROM production WHERE id = ?", (row_id,))
            row = c.fetchone()
            if row:
                self._modify_stock(c, row[0], -row[1], row[2])
            c.execute("DELETE FROM production WHERE id = ?", (row_id,))
        elif table_name == "inventory_logs":
            c.execute("SELECT item, change_qty, unit FROM inventory_logs WHERE id = ?", (row_id,))
            row = c.fetchone()
            if row and row[1] != 0:
                self._modify_stock(c, row[0], -row[1], row[2])
            c.execute("DELETE FROM inventory_logs WHERE id = ?", (row_id,))
        elif table_name == "sales":
            c.execute("SELECT item, quantity, unit FROM sales WHERE id = ?", (row_id,))
            row = c.fetchone()
            if row:
                self._modify_stock(c, row[0], abs(row[1]), row[2])
            c.execute("DELETE FROM sales WHERE id = ?", (row_id,))
        elif table_name == "payments":
            c.execute("DELETE FROM payments WHERE id = ?", (row_id,))
        elif table_name == "salary":
            c.execute("DELETE FROM salary WHERE id = ?", (row_id,))
        self.conn.commit()


# ==============================================================================
# 2. REUSABLE KIVY UI COMPONENTS (VIRTUALIZED RECYCLEVIEW & STYLED CONTROLS)
# ==============================================================================
class RoundedButton(Button):
    def __init__(self, bg_color=(0.1, 0.5, 0.3, 1), fg_color=(1, 1, 1, 1), radius=dp(8), **kwargs):
        super().__init__(**kwargs)
        self.background_normal = ""
        self.background_down = ""
        self.background_color = (0, 0, 0, 0)
        self.color = fg_color
        self.bold = True
        self._bg_color = bg_color
        self._radius = radius
        with self.canvas.before:
            self._col_inst = Color(*bg_color)
            self._rect = RoundedRectangle(pos=self.pos, size=self.size, radius=[radius])
        self.bind(pos=self._sync_bg, size=self._sync_bg, state=self._on_state)

    def _sync_bg(self, *args):
        self._rect.pos = self.pos
        self._rect.size = self.size

    def _on_state(self, instance, val):
        r, g, b, a = self._bg_color
        if val == "down":
            self._col_inst.rgba = (max(0, r - 0.12), max(0, g - 0.12), max(0, b - 0.12), a)
        else:
            self._col_inst.rgba = self._bg_color

    def set_theme(self, bg_color, fg_color):
        self._bg_color = bg_color
        self._col_inst.rgba = bg_color
        self.color = fg_color


class BadgeLabel(Label):
    def __init__(self, bg_color=(0.89, 0.91, 0.94, 1), fg_color=(0.12, 0.16, 0.23, 1), radius=dp(8), **kwargs):
        super().__init__(**kwargs)
        self.color = fg_color
        self.bold = True
        self.halign = "center"
        self.valign = "middle"
        self.bind(size=self._update_text_size)
        with self.canvas.before:
            self._col_inst = Color(*bg_color)
            self._rect = RoundedRectangle(pos=self.pos, size=self.size, radius=[radius])
        self.bind(pos=self._sync_bg, size=self._sync_bg)

    def _update_text_size(self, *args):
        self.text_size = (self.width - dp(12), self.height)

    def _sync_bg(self, *args):
        self._rect.pos = self.pos
        self._rect.size = self.size

    def set_colors(self, bg_color, fg_color):
        self._col_inst.rgba = bg_color
        self.color = fg_color


class StyledInput(TextInput):
    def __init__(self, **kwargs):
        kwargs.setdefault("multiline", False)
        kwargs.setdefault("font_size", sp(14))
        kwargs.setdefault("padding", [dp(10), dp(10), dp(10), dp(10)])
        kwargs.setdefault("background_color", (1, 1, 1, 1))
        kwargs.setdefault("foreground_color", (0.06, 0.09, 0.16, 1))
        kwargs.setdefault("hint_text_color", (0.55, 0.60, 0.67, 1))
        kwargs.setdefault("cursor_color", (0.08, 0.50, 0.24, 1))
        super().__init__(**kwargs)


class RVListRow(RecycleDataViewBehavior, Button):
    text = StringProperty("")
    on_tap = ObjectProperty(None, allownone=True)
    payload = ObjectProperty(None, allownone=True)

    def __init__(self, **kwargs):
        super().__init__(**kwargs)
        self.background_normal = ""
        self.background_color = (1, 1, 1, 1)
        self.color = (0.08, 0.11, 0.18, 1)
        self.font_size = sp(13)
        self.halign = "left"
        self.valign = "middle"
        self.padding = (dp(12), 0)
        self.bind(size=self._update_ts)

    def _update_ts(self, *args):
        self.text_size = (self.width - dp(24), self.height)

    def refresh_view_attrs(self, rv, index, data):
        self.background_color = (0.98, 0.99, 1.0, 1) if index % 2 == 0 else (0.94, 0.96, 0.99, 1)
        return super().refresh_view_attrs(rv, index, data)

    def on_release(self):
        if self.on_tap:
            self.on_tap(self.payload)


class VirtualListView(RecycleView):
    def __init__(self, **kwargs):
        super().__init__(**kwargs)
        layout = RecycleBoxLayout(
            default_size=(None, dp(42)),
            default_size_hint=(1, None),
            size_hint_y=None,
            orientation="vertical",
            spacing=dp(1),
        )
        layout.bind(minimum_height=layout.setter("height"))
        self.add_widget(layout)
        self.viewclass = RVListRow

    def set_rows(self, items_with_payload, on_tap_fn):
        self.data = [
            {"text": text, "payload": payload, "on_tap": on_tap_fn}
            for text, payload in items_with_payload
        ]


class SegmentBar(BoxLayout):
    """Touch-friendly segmented control replacing iOS UISegmentedControl."""
    def __init__(self, segments, accent_color, on_select, **kwargs):
        super().__init__(orientation="horizontal", spacing=dp(4), **kwargs)
        self.accent_color = accent_color
        self.on_select = on_select
        self.selected_index = 0
        self.buttons = []
        self.set_segments(segments)

    def set_segments(self, segments, keep_index=False):
        self.clear_widgets()
        self.buttons = []
        if not keep_index:
            self.selected_index = 0
        for idx, title in enumerate(segments):
            btn = RoundedButton(
                text=str(title),
                bg_color=self.accent_color,
                fg_color=(1, 1, 1, 1),
                radius=dp(7),
                font_size=sp(12.5),
            )
            btn.bind(on_release=lambda inst, i=idx: self.select(i))
            self.add_widget(btn)
            self.buttons.append(btn)
        self._refresh_styles()

    def select(self, idx, trigger=True):
        if not self.buttons:
            return
        self.selected_index = max(0, min(idx, len(self.buttons) - 1))
        self._refresh_styles()
        if trigger and self.on_select:
            self.on_select(self.selected_index)

    def _refresh_styles(self):
        for i, btn in enumerate(self.buttons):
            if i == self.selected_index:
                btn.set_theme(self.accent_color, (1, 1, 1, 1))
            else:
                btn.set_theme((0.91, 0.93, 0.96, 1), (0.20, 0.25, 0.33, 1))


# ==============================================================================
# 3. MAIN ANDROID APPLICATION
# ==============================================================================
class DairyManagerApp(App):
    def build(self):
        self.title = "Dairy Manager"
        os.makedirs(self.user_data_dir, exist_ok=True)
        db_path = os.path.join(self.user_data_dir, "dairy_business.db")
        self.db = Database(db_path)

        self.selected = {
            "prod": ("", "", 0.0),
            "inv": ("", "", 0.0),
            "sale": ("", "", 0.0),
        }
        self._selected_staff = None
        self.active_tab_idx = 0

        self.root_layout = BoxLayout(orientation="vertical")
        with self.root_layout.canvas.before:
            self._bg_color = Color(*TAB_SPECS[0][2])
            self._bg_rect = RoundedRectangle(pos=self.root_layout.pos, size=self.root_layout.size, radius=[0])
        self.root_layout.bind(pos=self._sync_root_bg, size=self._sync_root_bg)

        # Two-Row Colored Top Navigation Grid
        nav_grid = GridLayout(cols=3, rows=2, spacing=dp(6), padding=[dp(8), dp(8), dp(8), dp(8)], size_hint_y=None, height=dp(88))
        self.nav_buttons = []
        for idx, (title, accent, soft_bg) in enumerate(TAB_SPECS):
            btn = RoundedButton(text=title, bg_color=soft_bg, fg_color=accent, radius=dp(8), font_size=sp(13))
            btn.bind(on_release=lambda inst, i=idx: self.switch_tab(i))
            nav_grid.add_widget(btn)
            self.nav_buttons.append(btn)
        self.root_layout.add_widget(nav_grid)

        # Screen Container
        self.screen_box = BoxLayout(orientation="vertical", padding=[dp(10), dp(4), dp(10), dp(10)])
        self.root_layout.add_widget(self.screen_box)

        self.screens = [
            self._build_production_screen(),
            self._build_inventory_screen(),
            self._build_ledger_screen(),
            self._build_salary_screen(),
            self._build_sales_screen(),
            self._build_payments_screen(),
        ]

        self.switch_tab(0)
        return self.root_layout

    def _sync_root_bg(self, *args):
        self._bg_rect.pos = self.root_layout.pos
        self._bg_rect.size = self.root_layout.size

    def switch_tab(self, idx):
        self.active_tab_idx = idx
        _, accent, soft_bg = TAB_SPECS[idx]
        self._bg_color.rgba = soft_bg
        for i, btn in enumerate(self.nav_buttons):
            _, a_col, s_col = TAB_SPECS[i]
            if i == idx:
                btn.set_theme(a_col, (1, 1, 1, 1))
            else:
                btn.set_theme((1, 1, 1, 1), a_col)

        self.screen_box.clear_widgets()
        self.screen_box.add_widget(self.screens[idx])
        self.refresh_all()

    def _section_lbl(self, text, color):
        lbl = Label(
            text=text,
            color=color,
            bold=True,
            font_size=sp(12),
            size_hint_y=None,
            height=dp(22),
            halign="left",
            valign="middle",
        )
        lbl.bind(size=lambda inst, val: setattr(inst, "text_size", val))
        return lbl

    # ---------------- 1. PRODUCTION SCREEN ----------------
    def _build_production_screen(self):
        c_green = TAB_SPECS[0][1]
        box = BoxLayout(orientation="vertical", spacing=dp(8))
        box.add_widget(self._section_lbl("TOP PRODUCTS:", c_green))

        self.prod_top5 = SegmentBar([], c_green, lambda i: self._on_top5("prod", i), size_hint_y=None, height=dp(36))
        box.add_widget(self.prod_top5)

        self.prod_item_btn = RoundedButton(
            text="Select Product...",
            bg_color=(1, 1, 1, 1),
            fg_color=(0.06, 0.09, 0.16, 1),
            size_hint_y=None,
            height=dp(42),
        )
        self.prod_item_btn.bind(on_release=lambda x: self.open_item_picker("prod"))
        box.add_widget(self.prod_item_btn)

        row = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(42))
        self.prod_qty = StyledInput(hint_text="Produced Qty", input_filter="float")
        self.prod_unit_badge = BadgeLabel(text="Unit: -", bg_color=(0.86, 0.99, 0.91, 1), fg_color=(0.08, 0.33, 0.18, 1), size_hint_x=None, width=dp(96))
        row.add_widget(self.prod_qty)
        row.add_widget(self.prod_unit_badge)
        box.add_widget(row)

        self.prod_save_btn = RoundedButton(text="+ Log Production", bg_color=c_green, size_hint_y=None, height=dp(44))
        self.prod_save_btn.bind(on_release=self.save_production)
        box.add_widget(self.prod_save_btn)

        box.add_widget(self._section_lbl("PRODUCTION LOG (Tap entry for details)", c_green))
        self.prod_rv = VirtualListView()
        box.add_widget(self.prod_rv)
        return box

    # ---------------- 2. INVENTORY SCREEN ----------------
    def _build_inventory_screen(self):
        c_blue = TAB_SPECS[1][1]
        box = BoxLayout(orientation="vertical", spacing=dp(7))

        top_actions = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(38))
        b_add = RoundedButton(text="+ Item", bg_color=(0.06, 0.46, 0.43, 1), font_size=sp(13))
        b_add.bind(on_release=lambda x: self.open_add_item_modal())
        self.inv_edit_btn = RoundedButton(text="Edit Item", bg_color=(0.12, 0.25, 0.69, 1), font_size=sp(13))
        self.inv_edit_btn.bind(on_release=lambda x: self.open_edit_rate_modal())
        b_units = RoundedButton(text="Units", bg_color=(0.01, 0.41, 0.63, 1), font_size=sp(13))
        b_units.bind(on_release=lambda x: self.open_manage_units_modal())
        top_actions.add_widget(b_add)
        top_actions.add_widget(self.inv_edit_btn)
        top_actions.add_widget(b_units)
        box.add_widget(top_actions)

        self.inv_top5 = SegmentBar([], c_blue, lambda i: self._on_top5("inv", i), size_hint_y=None, height=dp(34))
        box.add_widget(self.inv_top5)

        self.inv_item_btn = RoundedButton(
            text="Select Product...",
            bg_color=(1, 1, 1, 1),
            fg_color=(0.06, 0.09, 0.16, 1),
            size_hint_y=None,
            height=dp(40),
        )
        self.inv_item_btn.bind(on_release=lambda x: self.open_item_picker("inv"))
        box.add_widget(self.inv_item_btn)

        adj_row = BoxLayout(orientation="horizontal", spacing=dp(6), size_hint_y=None, height=dp(42))
        self.inv_qty = StyledInput(hint_text="+Add / -Loss", size_hint_x=0.35)
        self.inv_reason = StyledInput(hint_text="Reason (Wastage/Opening)", size_hint_x=0.45)
        self.inv_unit_badge = BadgeLabel(text="Unit: -", bg_color=(0.86, 0.92, 1.0, 1), fg_color=(0.12, 0.23, 0.54, 1), size_hint_x=0.20)
        adj_row.add_widget(self.inv_qty)
        adj_row.add_widget(self.inv_reason)
        adj_row.add_widget(self.inv_unit_badge)
        box.add_widget(adj_row)

        self.inv_save_btn = RoundedButton(text="Log Stock Adjustment", bg_color=c_blue, size_hint_y=None, height=dp(42))
        self.inv_save_btn.bind(on_release=self.save_inventory)
        box.add_widget(self.inv_save_btn)

        box.add_widget(self._section_lbl("CURRENT AVAILABLE STOCK (Tap row to edit rate/unit)", c_blue))
        self.inv_stock_rv = VirtualListView(size_hint_y=0.45)
        box.add_widget(self.inv_stock_rv)

        box.add_widget(self._section_lbl("INVENTORY ADJUSTMENT LOG (Tap for details)", c_blue))
        self.inv_log_rv = VirtualListView(size_hint_y=0.55)
        box.add_widget(self.inv_log_rv)
        return box

    # ---------------- 3. LEDGER SCREEN ----------------
    def _build_ledger_screen(self):
        c_teal = TAB_SPECS[2][1]
        box = BoxLayout(orientation="vertical", spacing=dp(8))

        self.led_mode = SegmentBar(
            ["Customers (Dues & Purchases)", "Employees (Salary)"],
            c_teal,
            lambda i: self.refresh_ledger_list(),
            size_hint_y=None,
            height=dp(36),
        )
        box.add_widget(self.led_mode)

        search_row = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(42))
        self.led_search = StyledInput(hint_text="Search Name, ID, Phone, Address...")
        self.led_search.bind(text=lambda inst, val: self.refresh_ledger_list())
        self.led_add_btn = RoundedButton(text="+ Cust", bg_color=c_teal, size_hint_x=None, width=dp(84))
        self.led_add_btn.bind(on_release=self._on_ledger_add)
        search_row.add_widget(self.led_search)
        search_row.add_widget(self.led_add_btn)
        box.add_widget(search_row)

        self.led_summary = BadgeLabel(text="", bg_color=(0.80, 0.98, 0.95, 1), fg_color=(0.07, 0.37, 0.35, 1), size_hint_y=None, height=dp(32), font_size=sp(12))
        box.add_widget(self.led_summary)

        box.add_widget(self._section_lbl("TAP ANY PERSON FOR FULL HISTORY & DETAILS", c_teal))
        self.led_rv = VirtualListView()
        box.add_widget(self.led_rv)
        return box

    # ---------------- 4. SALARY SCREEN ----------------
    def _build_salary_screen(self):
        c_amber = TAB_SPECS[3][1]
        box = BoxLayout(orientation="vertical", spacing=dp(8))

        self.sal_type = SegmentBar(["Advance", "Salary Paid", "Monthly Due"], c_amber, lambda i: self.update_salary_balance_display(), size_hint_y=None, height=dp(36))
        box.add_widget(self.sal_type)

        staff_row = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(42))
        self.sal_staff_btn = RoundedButton(text="Select / Search Employee...", bg_color=(1, 1, 1, 1), fg_color=(0.06, 0.09, 0.16, 1))
        self.sal_staff_btn.bind(on_release=lambda x: self.open_person_picker("employee", "sal"))
        b_add_staff = RoundedButton(text="+ Staff", bg_color=(0.06, 0.46, 0.43, 1), size_hint_x=None, width=dp(84))
        b_add_staff.bind(on_release=lambda x: self.open_add_person_modal("employee", "sal"))
        staff_row.add_widget(self.sal_staff_btn)
        staff_row.add_widget(b_add_staff)
        box.add_widget(staff_row)

        self.sal_balance_banner = BadgeLabel(
            text="Net Payable: Rs.0  (Due: 0 | Adv: 0 | Paid: 0)",
            bg_color=(0.99, 0.95, 0.78, 1),
            fg_color=(0.57, 0.25, 0.05, 1),
            size_hint_y=None,
            height=dp(32),
            font_size=sp(12),
        )
        box.add_widget(self.sal_balance_banner)

        amt_row = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(42))
        self.sal_amount = StyledInput(hint_text="Amount (Rs.)", input_filter="float")
        self.sal_base_btn = RoundedButton(text="Base: Rs.0", bg_color=(0.47, 0.21, 0.06, 1), size_hint_x=None, width=dp(110), font_size=sp(12))
        self.sal_base_btn.bind(on_release=lambda x: self.open_edit_employee_modal())
        amt_row.add_widget(self.sal_amount)
        amt_row.add_widget(self.sal_base_btn)
        box.add_widget(amt_row)

        b_save = RoundedButton(text="Record Salary Entry", bg_color=c_amber, size_hint_y=None, height=dp(44))
        b_save.bind(on_release=self.save_salary)
        box.add_widget(b_save)

        box.add_widget(self._section_lbl("SALARY LOG (Tap entry for full balance & details)", c_amber))
        self.sal_rv = VirtualListView()
        box.add_widget(self.sal_rv)
        return box

    # ---------------- 5. SALES SCREEN ----------------
    def _build_sales_screen(self):
        c_purp = TAB_SPECS[4][1]
        box = BoxLayout(orientation="vertical", spacing=dp(7))

        self.sale_top5 = SegmentBar([], c_purp, lambda i: self._on_top5("sale", i), size_hint_y=None, height=dp(34))
        box.add_widget(self.sale_top5)

        item_row = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(40))
        self.sale_item_btn = RoundedButton(text="Select Product...", bg_color=(1, 1, 1, 1), fg_color=(0.06, 0.09, 0.16, 1))
        self.sale_item_btn.bind(on_release=lambda x: self.open_item_picker("sale"))
        self.sale_rate_badge = BadgeLabel(text="Rs.0/u", bg_color=(0.93, 0.91, 1.0, 1), fg_color=(0.30, 0.11, 0.58, 1), size_hint_x=None, width=dp(96))
        item_row.add_widget(self.sale_item_btn)
        item_row.add_widget(self.sale_rate_badge)
        box.add_widget(item_row)

        cust_row = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(40))
        self.sale_cust_btn = RoundedButton(text="Walk-in Customer (Tap to select)", bg_color=(1, 1, 1, 1), fg_color=(0.06, 0.09, 0.16, 1))
        self.sale_cust_btn.bind(on_release=lambda x: self.open_person_picker("customer", "sale"))
        b_add_cust = RoundedButton(text="+ Cust", bg_color=(0.06, 0.46, 0.43, 1), size_hint_x=None, width=dp(80))
        b_add_cust.bind(on_release=lambda x: self.open_add_person_modal("customer", "sale"))
        cust_row.add_widget(self.sale_cust_btn)
        cust_row.add_widget(b_add_cust)
        box.add_widget(cust_row)

        qty_row = BoxLayout(orientation="horizontal", spacing=dp(6), size_hint_y=None, height=dp(42))
        self.sale_qty = StyledInput(hint_text="Sold Qty", input_filter="float", size_hint_x=0.36)
        self.sale_qty.bind(text=lambda inst, val: self.recalculate_sale_total())
        self.sale_amount = StyledInput(hint_text="Total Rs.", input_filter="float", size_hint_x=0.42)
        self.sale_unit_badge = BadgeLabel(text="Unit: -", bg_color=(0.93, 0.91, 1.0, 1), fg_color=(0.30, 0.11, 0.58, 1), size_hint_x=0.22)
        qty_row.add_widget(self.sale_qty)
        qty_row.add_widget(self.sale_amount)
        qty_row.add_widget(self.sale_unit_badge)
        box.add_widget(qty_row)

        self.sale_status = SegmentBar(["Paid (Cash/QR)", "Credit (Due)"], c_purp, None, size_hint_y=None, height=dp(34))
        box.add_widget(self.sale_status)

        self.sale_save_btn = RoundedButton(text="Record Sale (Deducts Stock)", bg_color=c_purp, size_hint_y=None, height=dp(42))
        self.sale_save_btn.bind(on_release=self.save_sale)
        box.add_widget(self.sale_save_btn)

        box.add_widget(self._section_lbl("SALES LOG (Tap entry for details)", c_purp))
        self.sale_rv = VirtualListView()
        box.add_widget(self.sale_rv)
        return box

    # ---------------- 6. PAYMENTS SCREEN ----------------
    def _build_payments_screen(self):
        c_forest = TAB_SPECS[5][1]
        box = BoxLayout(orientation="vertical", spacing=dp(8))

        self.pay_type = SegmentBar(["Received (Due Clear)", "Paid (Farmer/Expense)"], c_forest, None, size_hint_y=None, height=dp(36))
        box.add_widget(self.pay_type)

        party_row = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(42))
        self.pay_party_input = StyledInput(hint_text="Customer / Party Name...")
        b_pick = RoundedButton(text="Select", bg_color=(0.06, 0.46, 0.43, 1), size_hint_x=None, width=dp(72))
        b_pick.bind(on_release=lambda x: self.open_person_picker("customer", "pay"))
        b_add = RoundedButton(text="+ Cust", bg_color=(0.08, 0.50, 0.24, 1), size_hint_x=None, width=dp(72))
        b_add.bind(on_release=lambda x: self.open_add_person_modal("customer", "pay"))
        party_row.add_widget(self.pay_party_input)
        party_row.add_widget(b_pick)
        party_row.add_widget(b_add)
        box.add_widget(party_row)

        self.pay_due_banner = BadgeLabel(text="Select or type customer / farmer name", bg_color=(0.82, 0.98, 0.90, 1), fg_color=(0.02, 0.37, 0.27, 1), size_hint_y=None, height=dp(28), font_size=sp(12))
        box.add_widget(self.pay_due_banner)

        self.pay_amount = StyledInput(hint_text="Amount (Rs.)", input_filter="float", size_hint_y=None, height=dp(42))
        self.pay_note = StyledInput(hint_text="Note (Cash / eSewa / Khalti / Bank)", size_hint_y=None, height=dp(42))
        box.add_widget(self.pay_amount)
        box.add_widget(self.pay_note)

        b_save = RoundedButton(text="Save Payment Entry", bg_color=c_forest, size_hint_y=None, height=dp(44))
        b_save.bind(on_release=self.save_payment)
        box.add_widget(b_save)

        box.add_widget(self._section_lbl("PAYMENTS LOG (Tap entry for details)", c_forest))
        self.pay_rv = VirtualListView()
        box.add_widget(self.pay_rv)
        return box

    # ==========================================================================
    # SELECTION, PICKERS & MODALS
    # ==========================================================================
    def _on_top5(self, mode, idx):
        segs = {"prod": self.prod_top5, "inv": self.inv_top5, "sale": self.sale_top5}[mode].buttons
        if 0 <= idx < len(segs):
            self.set_selected_item(mode, segs[idx].text)

    def set_selected_item(self, mode, item_name, default_unit=None, rate=None):
        if not item_name:
            return
        if default_unit is None or rate is None:
            details = self.db.get_item_details(item_name)
            if details:
                item_name, default_unit, rate = details
        unit_display = default_unit or "-"
        rate_val = float(rate or 0.0)
        self.selected[mode] = (item_name, default_unit or "", rate_val)

        if mode == "prod":
            self.prod_item_btn.text = f"Item: {item_name}  (Tap to change)"
            self.prod_unit_badge.text = unit_display
            self.prod_save_btn.text = f"+ Log {item_name} Production"
        elif mode == "inv":
            self.inv_item_btn.text = f"Item: {item_name}  (Tap to change)"
            self.inv_unit_badge.text = unit_display
            self.inv_edit_btn.text = f"Rs.{rate_val:g}/{unit_display}"
            self.inv_save_btn.text = f"Adjust {item_name} Stock"
        elif mode == "sale":
            self.sale_item_btn.text = f"Item: {item_name}"
            self.sale_unit_badge.text = unit_display
            self.sale_rate_badge.text = f"Rs.{rate_val:g}/{unit_display}"
            self.sale_save_btn.text = f"Sell {item_name} (Deducts Stock)"
            self.recalculate_sale_total()

    def recalculate_sale_total(self):
        _, _, rate = self.selected["sale"]
        try:
            qty = float(self.sale_qty.text)
            if rate > 0:
                self.sale_amount.text = f"{qty * rate:g}"
        except ValueError:
            pass

    def _make_modal_shell(self, title_text, bg_color, height_dp=dp(440)):
        modal = ModalView(size_hint=(0.94, None), height=height_dp, background_color=(0, 0, 0, 0.45))
        card = BoxLayout(orientation="vertical", padding=dp(14), spacing=dp(10))
        with card.canvas.before:
            Color(*bg_color)
            rect = RoundedRectangle(pos=card.pos, size=card.size, radius=[dp(14)])
        card.bind(pos=lambda i, v: setattr(rect, "pos", v), size=lambda i, v: setattr(rect, "size", v))

        hdr = Label(text=title_text, bold=True, font_size=sp(16), color=(0.06, 0.09, 0.16, 1), size_hint_y=None, height=dp(28))
        card.add_widget(hdr)
        modal.add_widget(card)
        return modal, card

    def open_item_picker(self, mode):
        modal, card = self._make_modal_shell("Select Product Item", (0.97, 0.98, 1.0, 1), dp(420))
        search = StyledInput(hint_text="Filter items...", size_hint_y=None, height=dp(42))
        rv = VirtualListView()
        all_items = self.db.get_all_items()

        def populate(q=""):
            ql = q.strip().lower()
            rows = [
                (f"{name} ({unit}) — Rs.{rate:g}", name)
                for name, unit, rate in all_items
                if not ql or ql in name.lower()
            ]
            rv.set_rows(rows, on_pick)

        def on_pick(item_name):
            self.set_selected_item(mode, item_name)
            modal.dismiss()

        search.bind(text=lambda i, v: populate(v))
        populate()
        close_btn = RoundedButton(text="Cancel", bg_color=(0.28, 0.33, 0.41, 1), size_hint_y=None, height=dp(42))
        close_btn.bind(on_release=lambda x: modal.dismiss())

        card.add_widget(search)
        card.add_widget(rv)
        card.add_widget(close_btn)
        modal.open()

    def open_person_picker(self, person_type, return_tab):
        is_cust = (person_type == "customer")
        modal, card = self._make_modal_shell(
            "Select Customer" if is_cust else "Select Employee",
            (0.94, 0.99, 0.98, 1) if is_cust else (1.0, 0.98, 0.92, 1),
            dp(440),
        )
        search = StyledInput(hint_text="Search by Name, ID, or Phone...", size_hint_y=None, height=dp(42))
        rv = VirtualListView()
        raw_records = self.db.get_customers_with_dues() if is_cust else self.db.get_employees_with_balances()

        def populate(q=""):
            ql = q.strip().lower()
            rows = []
            if is_cust and return_tab == "sale":
                rows.append(("Walk-in Customer (No Due Tracking)", None))
            for rec in raw_records:
                uid, name, phone, addr = rec[0], rec[1], rec[2], rec[3]
                if not ql or ql in uid.lower() or ql in name.lower() or ql in phone.lower() or ql in addr.lower():
                    if is_cust:
                        due = float(rec[4])
                        tag = f" [Due: Rs.{due:g}]" if due > 0 else ""
                        rows.append((f"{uid} | {name}{tag}", rec))
                    else:
                        net = float(rec[5])
                        tag = f" [Net: Rs.{net:g}]" if net != 0 else ""
                        rows.append((f"{uid} | {name}{tag}", rec))
            rv.set_rows(rows, on_pick)

        def on_pick(rec):
            if rec is None:
                self.sale_cust_btn.text = "Walk-in Customer"
            elif is_cust:
                uid, name, phone, addr, net_due = rec
                lbl = f"{uid} - {name}"
                if return_tab == "sale":
                    due_txt = f"Due: Rs.{net_due:g}" if net_due > 0 else "No Due"
                    self.sale_cust_btn.text = f"{lbl} ({due_txt})"
                elif return_tab == "pay":
                    self.pay_party_input.text = lbl
                    self.pay_due_banner.text = f"{lbl} | Current Due: Rs.{net_due:g}"
                    if self.pay_type.selected_index == 0 and net_due > 0:
                        self.pay_amount.text = f"{net_due:g}"
            else:
                uid, name, phone, addr, base_sal, net_pay = rec
                self._selected_staff = (uid, name, phone, addr, base_sal)
                lbl = f"{uid} - {name}"
                self.sal_staff_btn.text = lbl
                self.sal_base_btn.text = f"Base: Rs.{base_sal:g}"
                self.update_salary_balance_display(lbl)
            modal.dismiss()

        search.bind(text=lambda i, v: populate(v))
        populate()
        close_btn = RoundedButton(text="Close", bg_color=(0.28, 0.33, 0.41, 1), size_hint_y=None, height=dp(42))
        close_btn.bind(on_release=lambda x: modal.dismiss())

        card.add_widget(search)
        card.add_widget(rv)
        card.add_widget(close_btn)
        modal.open()

    # ---------------- SCROLLABLE 6-UNIT PICKER & MANAGE UNITS ----------------
    def _build_scrollable_unit_grid(self, unit_input):
        scroll = ScrollView(do_scroll_x=True, do_scroll_y=False, size_hint_y=None, height=dp(84))
        grid = GridLayout(rows=2, spacing=dp(6), size_hint=(None, 1))
        grid.bind(minimum_width=grid.setter("width"))
        scroll.add_widget(grid)

        def rebuild():
            grid.clear_widgets()
            units = self.db.get_all_units()
            # 3 columns per screen page => 6 units visible at once
            col_w = (Window.width * 0.94 - dp(40)) / 3.0
            for u_name in units:
                b = RoundedButton(
                    text=u_name,
                    bg_color=(0.86, 0.92, 1.0, 1),
                    fg_color=(0.12, 0.23, 0.54, 1),
                    radius=dp(7),
                    font_size=sp(13),
                    size_hint=(None, None),
                    size=(col_w, dp(36)),
                )
                b.bind(on_release=lambda inst: setattr(unit_input, "text", inst.text))
                grid.add_widget(b)

        rebuild()
        return scroll, rebuild

    def open_manage_units_modal(self, on_changed=None):
        modal, card = self._make_modal_shell("Manage Units (Add / Remove)", (0.94, 0.96, 1.0, 1), dp(430))
        add_row = BoxLayout(orientation="horizontal", spacing=dp(8), size_hint_y=None, height=dp(42))
        u_tf = StyledInput(hint_text="New Unit (e.g. Crate, Tin, Bottle)")
        b_add = RoundedButton(text="+ Add", bg_color=(0.06, 0.46, 0.43, 1), size_hint_x=None, width=dp(80))
        add_row.add_widget(u_tf)
        add_row.add_widget(b_add)
        card.add_widget(add_row)

        card.add_widget(self._section_lbl("SAVED UNITS (Tap any unit to delete)", (0.11, 0.31, 0.85, 1)))
        rv = VirtualListView()
        card.add_widget(rv)

        def reload():
            rv.set_rows([(f"{u}   (Tap to Remove)", u) for u in self.db.get_all_units()], remove_u)

        def add_u(btn):
            added = self.db.add_unit(u_tf.text)
            if added:
                u_tf.text = ""
                reload()
                if on_changed:
                    on_changed(added)

        def remove_u(u_name):
            if len(self.db.get_all_units()) <= 1:
                return
            self.db.remove_unit(u_name)
            reload()
            if on_changed:
                on_changed(None)

        b_add.bind(on_release=add_u)
        reload()

        done_btn = RoundedButton(text="Done", bg_color=(0.28, 0.33, 0.41, 1), size_hint_y=None, height=dp(42))
        done_btn.bind(on_release=lambda x: modal.dismiss())
        card.add_widget(done_btn)
        modal.open()

    def open_add_item_modal(self):
        modal, card = self._make_modal_shell("Add New Item, Unit & Rate", (0.94, 0.96, 1.0, 1), dp(430))
        name_tf = StyledInput(hint_text="Product Name (e.g. Khowa, Lassi)", size_hint_y=None, height=dp(42))
        rate_tf = StyledInput(hint_text="Selling Rate (Rs. per unit)", input_filter="float", size_hint_y=None, height=dp(42))

        u_hdr = BoxLayout(orientation="horizontal", size_hint_y=None, height=dp(28))
        u_hdr.add_widget(self._section_lbl("Unit (Swipe grid for more):", (0.11, 0.31, 0.85, 1)))
        b_manage = RoundedButton(text="+ / - Units", bg_color=(0.01, 0.41, 0.63, 1), size_hint_x=None, width=dp(92), font_size=sp(11.5))
        u_hdr.add_widget(b_manage)

        unit_tf = StyledInput(text="Liters", hint_text="Unit", size_hint_y=None, height=dp(42))
        u_scroll, rebuild_u = self._build_scrollable_unit_grid(unit_tf)

        b_manage.bind(on_release=lambda x: self.open_manage_units_modal(
            on_changed=lambda new_u: (rebuild_u(), setattr(unit_tf, "text", new_u) if new_u else None)
        ))

        def do_save(btn):
            nm = name_tf.text.strip().title()
            un = unit_tf.text.strip().title()
            if not nm or not un:
                return
            try:
                rt = float(rate_tf.text) if rate_tf.text.strip() else 0.0
            except ValueError:
                return
            self.db.add_item(nm, un, rt)
            self.refresh_all()
            self.set_selected_item("inv", nm, un, rt)
            modal.dismiss()

        btns = BoxLayout(orientation="horizontal", spacing=dp(10), size_hint_y=None, height=dp(44))
        b_save = RoundedButton(text="Save Item", bg_color=(0.11, 0.31, 0.85, 1))
        b_save.bind(on_release=do_save)
        b_cancel = RoundedButton(text="Cancel", bg_color=(0.28, 0.33, 0.41, 1))
        b_cancel.bind(on_release=lambda x: modal.dismiss())
        btns.add_widget(b_save)
        btns.add_widget(b_cancel)

        for w in [name_tf, rate_tf, u_hdr, unit_tf, u_scroll, btns]:
            card.add_widget(w)
        modal.open()

    def open_edit_rate_modal(self, item_name=None):
        if not item_name:
            item_name = self.selected["inv"][0]
        details = self.db.get_item_details(item_name)
        if not details:
            self.open_add_item_modal()
            return
        item_name, cur_unit, cur_rate = details

        modal, card = self._make_modal_shell(f"Edit: {item_name}", (0.94, 0.96, 1.0, 1), dp(380))
        rate_tf = StyledInput(text=f"{cur_rate:g}" if cur_rate > 0 else "", hint_text="New Rate (Rs.)", input_filter="float", size_hint_y=None, height=dp(42))

        u_hdr = BoxLayout(orientation="horizontal", size_hint_y=None, height=dp(28))
        u_hdr.add_widget(self._section_lbl("Unit (Swipe grid for more):", (0.11, 0.31, 0.85, 1)))
        b_manage = RoundedButton(text="+ / - Units", bg_color=(0.01, 0.41, 0.63, 1), size_hint_x=None, width=dp(92), font_size=sp(11.5))
        u_hdr.add_widget(b_manage)

        unit_tf = StyledInput(text=cur_unit, hint_text="Unit", size_hint_y=None, height=dp(42))
        u_scroll, rebuild_u = self._build_scrollable_unit_grid(unit_tf)

        b_manage.bind(on_release=lambda x: self.open_manage_units_modal(
            on_changed=lambda new_u: (rebuild_u(), setattr(unit_tf, "text", new_u) if new_u else None)
        ))

        def do_save(btn):
            un = unit_tf.text.strip().title()
            if not un:
                return
            try:
                rt = float(rate_tf.text) if rate_tf.text.strip() else 0.0
            except ValueError:
                return
            self.db.update_item_rate_and_unit(item_name, rt, un)
            for m in ["prod", "inv", "sale"]:
                if self.selected[m][0].lower() == item_name.lower():
                    self.set_selected_item(m, item_name, un, rt)
            self.refresh_all()
            modal.dismiss()

        btns = BoxLayout(orientation="horizontal", spacing=dp(10), size_hint_y=None, height=dp(44))
        b_save = RoundedButton(text="Save Rate & Unit", bg_color=(0.11, 0.31, 0.85, 1))
        b_save.bind(on_release=do_save)
        b_cancel = RoundedButton(text="Cancel", bg_color=(0.28, 0.33, 0.41, 1))
        b_cancel.bind(on_release=lambda x: modal.dismiss())
        btns.add_widget(b_save)
        btns.add_widget(b_cancel)

        for w in [rate_tf, u_hdr, unit_tf, u_scroll, btns]:
            card.add_widget(w)
        modal.open()

    def open_add_person_modal(self, person_type, return_tab):
        is_cust = (person_type == "customer")
        next_uid = self.db.get_next_uid(is_cust)
        modal, card = self._make_modal_shell(
            f"Add {'Customer' if is_cust else 'Employee'} ({next_uid})",
            (0.94, 0.99, 0.98, 1) if is_cust else (1.0, 0.98, 0.92, 1),
            dp(330 if is_cust else 380),
        )
        name_tf = StyledInput(hint_text="Full Name (Required)", size_hint_y=None, height=dp(42))
        phone_tf = StyledInput(hint_text="Phone Number", size_hint_y=None, height=dp(42))
        addr_tf = StyledInput(hint_text="Address", size_hint_y=None, height=dp(42))
        base_tf = None if is_cust else StyledInput(hint_text="Monthly Base Salary Rs. (Optional)", input_filter="float", size_hint_y=None, height=dp(42))

        def do_save(btn):
            nm = name_tf.text.strip()
            if not nm:
                return
            if is_cust:
                rec = self.db.add_customer(nm, phone_tf.text, addr_tf.text)
                if rec:
                    lbl = f"{rec[0]} - {rec[1]}"
                    if return_tab == "sale":
                        self.sale_cust_btn.text = f"{lbl} (No Due)"
                    elif return_tab == "pay":
                        self.pay_party_input.text = lbl
                        self.pay_due_banner.text = f"{lbl} | Current Due: Rs.0"
            else:
                try:
                    bs = float(base_tf.text) if base_tf.text.strip() else 0.0
                except ValueError:
                    return
                rec = self.db.add_employee(nm, phone_tf.text, addr_tf.text, bs)
                if rec:
                    self._selected_staff = rec
                    lbl = f"{rec[0]} - {rec[1]}"
                    self.sal_staff_btn.text = lbl
                    self.sal_base_btn.text = f"Base: Rs.{bs:g}"
                    self.update_salary_balance_display(lbl)
            self.refresh_ledger_list()
            modal.dismiss()

        btns = BoxLayout(orientation="horizontal", spacing=dp(10), size_hint_y=None, height=dp(44))
        b_save = RoundedButton(text="Save", bg_color=(0.06, 0.46, 0.43, 1) if is_cust else (0.71, 0.33, 0.04, 1))
        b_save.bind(on_release=do_save)
        b_cancel = RoundedButton(text="Cancel", bg_color=(0.28, 0.33, 0.41, 1))
        b_cancel.bind(on_release=lambda x: modal.dismiss())
        btns.add_widget(b_save)
        btns.add_widget(b_cancel)

        for w in [name_tf, phone_tf, addr_tf] + ([base_tf] if base_tf else []) + [btns]:
            card.add_widget(w)
        modal.open()

    def open_edit_employee_modal(self, direct_label=None):
        lbl = direct_label if direct_label else self.sal_staff_btn.text.strip()
        emp = self.db.get_employee_by_label(lbl) if lbl else None
        if not emp:
            self.open_add_person_modal("employee", "sal")
            return
        uid, name, phone, addr, base_sal = emp
        modal, card = self._make_modal_shell(f"Edit: {uid} - {name}", (1.0, 0.98, 0.92, 1), dp(330))
        ph_tf = StyledInput(text=phone, hint_text="Phone Number", size_hint_y=None, height=dp(42))
        ad_tf = StyledInput(text=addr, hint_text="Address", size_hint_y=None, height=dp(42))
        sal_tf = StyledInput(text=f"{base_sal:g}" if base_sal > 0 else "", hint_text="Monthly Base Salary (Rs.)", input_filter="float", size_hint_y=None, height=dp(42))

        def do_save(btn):
            try:
                nb = float(sal_tf.text) if sal_tf.text.strip() else 0.0
            except ValueError:
                return
            self.db.update_employee_details(uid, ph_tf.text, ad_tf.text, nb)
            self._selected_staff = (uid, name, ph_tf.text.strip(), ad_tf.text.strip().title(), nb)
            if self.sal_staff_btn.text.startswith(uid):
                self.sal_base_btn.text = f"Base: Rs.{nb:g}"
                self.update_salary_balance_display(f"{uid} - {name}")
            self.refresh_ledger_list()
            modal.dismiss()

        btns = BoxLayout(orientation="horizontal", spacing=dp(10), size_hint_y=None, height=dp(44))
        b_save = RoundedButton(text="Save Info", bg_color=(0.71, 0.33, 0.04, 1))
        b_save.bind(on_release=do_save)
        b_cancel = RoundedButton(text="Cancel", bg_color=(0.28, 0.33, 0.41, 1))
        b_cancel.bind(on_release=lambda x: modal.dismiss())
        btns.add_widget(b_save)
        btns.add_widget(b_cancel)

        for w in [ph_tf, ad_tf, sal_tf, btns]:
            card.add_widget(w)
        modal.open()

    # ---------------- LEDGER & LOG DETAIL MODALS ----------------
    def _on_ledger_add(self, btn):
        is_cust = (self.led_mode.selected_index == 0)
        self.open_add_person_modal("customer" if is_cust else "employee", "ledger")

    def refresh_ledger_list(self):
        is_cust = (self.led_mode.selected_index == 0)
        self.led_add_btn.text = "+ Cust" if is_cust else "+ Staff"
        q = self.led_search.text.strip().lower()
        rows = []

        if is_cust:
            all_c = self.db.get_customers_with_dues()
            tot_due = 0.0
            for uid, name, phone, addr, net_due in all_c:
                net_due = float(net_due)
                tot_due += max(0.0, net_due)
                if not q or q in uid.lower() or q in name.lower() or q in phone.lower() or q in addr.lower():
                    tag = f"Due: Rs.{net_due:g}" if net_due > 0 else ("Adv: Rs." + f"{abs(net_due):g}" if net_due < 0 else "Clear")
                    rows.append((f"{uid} | {name} — {tag}", ("cust", uid, name, phone, addr)))
            self.led_summary.text = f"Customers: {len(all_c)}  |  Total Market Due: Rs.{tot_due:,.0f}"
        else:
            all_e = self.db.get_employees_with_balances()
            tot_pay = 0.0
            for uid, name, phone, addr, base_sal, net_pay in all_e:
                net_pay = float(net_pay)
                tot_pay += max(0.0, net_pay)
                if not q or q in uid.lower() or q in name.lower() or q in phone.lower() or q in addr.lower():
                    tag = f"Payable: Rs.{net_pay:g}" if net_pay > 0 else ("Adv: Rs." + f"{abs(net_pay):g}" if net_pay < 0 else "Settled")
                    rows.append((f"{uid} | {name} — {tag}", ("emp", uid, name, phone, addr, base_sal)))
            self.led_summary.text = f"Staff: {len(all_e)}  |  Total Salary Payable: Rs.{tot_pay:,.0f}"

        self.led_rv.set_rows(rows, self._on_ledger_row_tap)

    def _on_ledger_row_tap(self, payload):
        if not payload:
            return
        if payload[0] == "cust":
            _, uid, name, phone, addr = payload
            tot_b, cred_b, tot_p, net_due, hist = self.db.get_customer_full_history(uid, name)
            modal, card = self._make_modal_shell(f"{uid} - {name}", (0.94, 0.99, 0.98, 1), dp(500))
            summary = Label(
                text=(
                    f"Phone: {phone or '-'}  |  Address: {addr or '-'}\n"
                    f"Total Purchases: Rs.{tot_b:,.0f} (Credit: Rs.{cred_b:,.0f})\n"
                    f"Total Paid: Rs.{tot_p:,.0f}  |  Net Due: Rs.{net_due:,.0f}"
                ),
                color=(0.06, 0.09, 0.16, 1),
                font_size=sp(13),
                size_hint_y=None,
                height=dp(68),
                halign="left",
                valign="middle",
            )
            summary.bind(size=lambda i, v: setattr(i, "text_size", v))
            card.add_widget(summary)
            rv = VirtualListView()
            rv.set_rows([(h, None) for h in (hist or ["No purchases or payments yet."])], None)
            card.add_widget(rv)
            close_btn = RoundedButton(text="Close", bg_color=(0.28, 0.33, 0.41, 1), size_hint_y=None, height=dp(42))
            close_btn.bind(on_release=lambda x: modal.dismiss())
            card.add_widget(close_btn)
            modal.open()
        else:
            _, uid, name, phone, addr, base_sal = payload
            due, adv, paid, net_pay, hist = self.db.get_employee_full_history(uid, name)
            modal, card = self._make_modal_shell(f"{uid} - {name}", (1.0, 0.98, 0.92, 1), dp(500))
            summary = Label(
                text=(
                    f"Phone: {phone or '-'}  |  Base Salary: Rs.{base_sal:,.0f}\n"
                    f"Due: Rs.{due:,.0f} | Adv: Rs.{adv:,.0f} | Paid: Rs.{paid:,.0f}\n"
                    f"Net Salary Payable: Rs.{net_pay:,.0f}"
                ),
                color=(0.06, 0.09, 0.16, 1),
                font_size=sp(13),
                size_hint_y=None,
                height=dp(68),
                halign="left",
                valign="middle",
            )
            summary.bind(size=lambda i, v: setattr(i, "text_size", v))
            card.add_widget(summary)
            rv = VirtualListView()
            rv.set_rows([(h, None) for h in (hist or ["No salary entries yet."])], None)
            card.add_widget(rv)

            btns = BoxLayout(orientation="horizontal", spacing=dp(10), size_hint_y=None, height=dp(42))
            b_edit = RoundedButton(text="Edit Info / Base", bg_color=(0.71, 0.33, 0.04, 1))
            b_edit.bind(on_release=lambda x: (modal.dismiss(), self.open_edit_employee_modal(f"{uid} - {name}")))
            b_close = RoundedButton(text="Close", bg_color=(0.28, 0.33, 0.41, 1))
            b_close.bind(on_release=lambda x: modal.dismiss())
            btns.add_widget(b_edit)
            btns.add_widget(b_close)
            card.add_widget(btns)
            modal.open()

    def _open_log_detail(self, payload):
        if not payload:
            return
        table_name, row_id, detail_text = payload
        modal, card = self._make_modal_shell("Entry Details", (0.97, 0.98, 1.0, 1), dp(360))
        lbl = Label(
            text=detail_text,
            color=(0.06, 0.09, 0.16, 1),
            font_size=sp(14),
            halign="left",
            valign="top",
        )
        lbl.bind(size=lambda i, v: setattr(i, "text_size", v))
        card.add_widget(lbl)

        btns = BoxLayout(orientation="horizontal", spacing=dp(10), size_hint_y=None, height=dp(44))
        b_del = RoundedButton(text="Delete Entry", bg_color=(0.86, 0.15, 0.15, 1))
        b_del.bind(on_release=lambda x: (self.db.delete_log_entry(table_name, row_id), self.refresh_all(), modal.dismiss()))
        b_close = RoundedButton(text="Close", bg_color=(0.28, 0.33, 0.41, 1))
        b_close.bind(on_release=lambda x: modal.dismiss())
        btns.add_widget(b_del)
        btns.add_widget(b_close)
        card.add_widget(btns)
        modal.open()

    # ---------------- SALARY DISPLAY & SAVE HANDLERS ----------------
    def update_salary_balance_display(self, staff_label=None):
        lbl = staff_label if staff_label is not None else self.sal_staff_btn.text.strip()
        if not lbl or lbl.startswith("Select /"):
            self.sal_balance_banner.text = "Net Payable: Rs.0  (Due: 0 | Adv: 0 | Paid: 0)"
            return
        due, adv, paid, net = self.db.get_employee_balance(lbl)
        self.sal_balance_banner.text = f"Net Payable: Rs.{net:g}  (Due: {due:g} | Adv: {adv:g} | Paid: {paid:g})"
        tx_type = self.sal_type.buttons[self.sal_type.selected_index].text
        if tx_type == "Salary Paid" and net > 0:
            self.sal_amount.text = f"{net:g}"
        elif tx_type == "Monthly Due" and self._selected_staff and self._selected_staff[4] > 0:
            self.sal_amount.text = f"{self._selected_staff[4]:g}"

    def save_production(self, btn):
        item, unit, _ = self.selected["prod"]
        if not item:
            return
        try:
            qty = float(self.prod_qty.text)
        except ValueError:
            return
        self.db.add_production(item, qty, unit)
        self.prod_qty.text = ""
        self.refresh_all()

    def save_inventory(self, btn):
        item, unit, _ = self.selected["inv"]
        if not item:
            return
        try:
            qty = float(self.inv_qty.text)
        except ValueError:
            return
        self.db.adjust_inventory(item, qty, unit, self.inv_reason.text.strip())
        self.inv_qty.text = ""
        self.inv_reason.text = ""
        self.refresh_all()

    def save_sale(self, btn):
        item, unit, _ = self.selected["sale"]
        if not item:
            return
        try:
            qty = float(self.sale_qty.text)
            amt = float(self.sale_amount.text)
        except ValueError:
            return
        status = "Paid" if self.sale_status.selected_index == 0 else "Credit"
        raw_cust = self.sale_cust_btn.text
        cust = "Walk-in Customer" if raw_cust.startswith("Walk-in") else raw_cust.split(" (")[0].strip()
        self.db.add_sale(cust, item, qty, unit, amt, status)
        if cust != "Walk-in Customer":
            _, _, net_due = self.db.get_customer_balance(cust)
            self.sale_cust_btn.text = f"{cust} (Due: Rs.{net_due:g})"
        self.sale_qty.text = ""
        self.sale_amount.text = ""
        self.refresh_all()

    def save_payment(self, btn):
        try:
            amt = float(self.pay_amount.text)
        except ValueError:
            return
        party = self.pay_party_input.text.strip()
        if not party:
            return
        p_type = self.pay_type.buttons[self.pay_type.selected_index].text
        self.db.add_payment(party, p_type, amt, self.pay_note.text.strip())
        _, _, net_due = self.db.get_customer_balance(party)
        self.pay_due_banner.text = f"{party} | Remaining Due: Rs.{net_due:g}"
        self.pay_amount.text = ""
        self.pay_note.text = ""
        self.refresh_all()

    def save_salary(self, btn):
        try:
            amt = float(self.sal_amount.text)
        except ValueError:
            return
        staff = self.sal_staff_btn.text.strip()
        if not staff or staff.startswith("Select /"):
            return
        tx_type = self.sal_type.buttons[self.sal_type.selected_index].text
        self.db.add_salary(staff, tx_type, amt)
        self.sal_amount.text = ""
        self.update_salary_balance_display(staff)
        self.refresh_all()

    # ---------------- REFRESH ALL TABLES ----------------
    def refresh_all(self):
        top_items = self.db.get_top_5_items()
        top_names = [n for n, _, _ in top_items]

        for mode, seg_bar in [("prod", self.prod_top5), ("inv", self.inv_top5), ("sale", self.sale_top5)]:
            seg_bar.set_segments(top_names, keep_index=True)
            cur = self.selected[mode][0]
            if top_items and (not cur or not self.db.get_item_details(cur)):
                self.set_selected_item(mode, *top_items[0])
            elif cur in top_names:
                seg_bar.select(top_names.index(cur), trigger=False)

        c = self.db.conn.cursor()

        # 1. Production
        c.execute("SELECT id, date, item, quantity, unit FROM production ORDER BY id DESC LIMIT 100")
        self.prod_rv.set_rows([
            (f"[{d}] +{q:g} {u} {i}", ("production", rid, f"ID: PROD-{rid:04d}\nDate: {d}\nItem: {i}\nQty: +{q:g} {u}"))
            for rid, d, i, q, u in c.fetchall()
        ], self._open_log_detail)

        # 2A. Stock
        c.execute('''SELECT i.name, COALESCE(inv.stock, 0), i.default_unit, COALESCE(i.rate, 0)
                     FROM items i LEFT JOIN inventory inv ON i.name = inv.item ORDER BY i.name ASC''')
        self.inv_stock_rv.set_rows([
            (f"{n}: {st:.2f} {u} @ Rs.{rt:g}", n) for n, st, u, rt in c.fetchall()
        ], lambda item_nm: (self.set_selected_item("inv", item_nm), self.open_edit_rate_modal(item_nm)))

        # 2B. Inventory Logs
        c.execute("SELECT id, date, item, change_qty, unit, reason FROM inventory_logs ORDER BY id DESC LIMIT 100")
        self.inv_log_rv.set_rows([
            (
                f"[{d}] {i}: {'+' if q >= 0 else ''}{q:g} {u} ({r})" if q != 0 else f"[{d}] {i}: {r}",
                ("inventory_logs", rid, f"ID: INV-{rid:04d}\nDate: {d}\nItem: {i}\nChange: {q:g} {u}\nReason:\n{r}")
            )
            for rid, d, i, q, u, r in c.fetchall()
        ], self._open_log_detail)

        # 3. Sales
        c.execute("SELECT id, date, customer, item, quantity, unit, total_amount, payment_status FROM sales ORDER BY id DESC LIMIT 100")
        self.sale_rv.set_rows([
            (
                f"[{d}] {cust} | {q:g} {u} {i} = Rs.{amt:g} ({st})",
                ("sales", rid, f"Receipt: SALE-{rid:04d}\nDate: {d}\nCustomer: {cust}\nItem: {i} ({q:g} {u})\nTotal: Rs.{amt:,.2f} [{st}]")
            )
            for rid, d, cust, i, q, u, amt, st in c.fetchall()
        ], self._open_log_detail)

        # 4. Payments
        c.execute("SELECT id, date, party_name, type, amount, note FROM payments ORDER BY id DESC LIMIT 100")
        self.pay_rv.set_rows([
            (
                f"[{d}] {'IN' if 'Received' in t else 'OUT'} | {p}: Rs.{a:g}",
                ("payments", rid, f"Voucher: PAY-{rid:04d}\nDate: {d}\nType: {t}\nParty: {p}\nAmount: Rs.{a:,.2f}\nNote:\n{n or 'None'}")
            )
            for rid, d, p, t, a, n in c.fetchall()
        ], self._open_log_detail)

        # 5. Salary
        c.execute("SELECT id, date, staff_name, tx_type, amount FROM salary ORDER BY id DESC LIMIT 100")
        self.sal_rv.set_rows([
            (
                f"[{d}] {s} - {t}: Rs.{a:g}",
                ("salary", rid, f"Entry: SAL-{rid:04d}\nDate: {d}\nEmployee: {s}\nType: {t}\nAmount: Rs.{a:,.2f}")
            )
            for rid, d, s, t, a in c.fetchall()
        ], self._open_log_detail)

        self.refresh_ledger_list()


if __name__ == "__main__":
    DairyManagerApp().run()