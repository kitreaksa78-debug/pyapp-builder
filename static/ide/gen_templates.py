#!/usr/bin/env python3
"""Generate new_templates.js.txt — new TPL entries for the universal IDE.

Each template value is a JS single-quoted string literal (with surrounding
quotes included) built from raw source lines. jss() escapes the content and
joins lines with \n. q() wraps the result in quotes.
"""
import os

HERE = os.path.dirname(os.path.abspath(__file__))

def js_str(s):
    out = []
    for ch in s:
        if ch == '\\':
            out.append('\\\\')
        elif ch == "'":
            out.append("\\'")
        elif ch == '\n':
            out.append('\\n')
        elif ch == '"':
            out.append('\\"')
        else:
            out.append(ch)
    return ''.join(out)

def jss(lines):
    return '\\n'.join(js_str(ln) for ln in lines)

def q(lines):
    """Return a complete JS single-quoted string literal (with quotes)."""
    return "'" + jss(lines) + "'"

# ---------------------------------------------------------------------------
# TEMPLATE SOURCE CONTENT
# ---------------------------------------------------------------------------

HELL_OKT = [
    'package org.pyapp.demo',
    '',
    'import android.app.Activity',
    'import android.os.Bundle',
    'import android.widget.TextView',
    '',
    'class MainActivity : Activity() {',
    '    override fun onCreate(savedInstanceState: Bundle?) {',
    '        super.onCreate(savedInstanceState)',
    '        val tv = TextView(this).apply {',
    '            text = "សួស្តី ពិភព 👋"',
    '            setTextColor(android.graphics.Color.WHITE)',
    '        }',
    '        setContentView(tv)',
    '    }',
    '}',
]

CAMERA_KT = [
    'package org.pyapp.demo',
    '',
    'import android.Manifest',
    'import android.app.Activity',
    'import android.content.pm.PackageManager',
    'import android.os.Bundle',
    'import android.widget.Toast',
    'import androidx.core.app.ActivityCompat',
    'import androidx.core.content.ContextCompat',
    '',
    'class MainActivity : Activity() {',
    '    private val REQUEST_CAMERA = 101',
    '    override fun onCreate(savedInstanceState: Bundle?) {',
    '        super.onCreate(savedInstanceState)',
    '        setContentView(android.view.View(this))',
    '        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)',
    '            != PackageManager.PERMISSION_GRANTED) {',
    '            ActivityCompat.requestPermissions(this,',
    '                arrayOf(Manifest.permission.CAMERA), REQUEST_CAMERA)',
    '        } else {',
    '            Toast.makeText(this, "Camera ready", Toast.LENGTH_SHORT).show()',
    '        }',
    '    }',
    '    override fun onRequestPermissionsResult(req: Int, perms: Array<out String>,',
    '                                            grants: IntArray) {',
    '        super.onRequestPermissionsResult(req, perms, grants)',
    '        if (req == REQUEST_CAMERA && grants.getOrNull(0) == PackageManager.PERMISSION_GRANTED) {',
    '            Toast.makeText(this, "Camera granted", Toast.LENGTH_SHORT).show()',
    '        }',
    '    }',
    '}',
]

BLUE_KT = [
    'package org.pyapp.demo',
    '',
    'import android.app.Activity',
    'import android.bluetooth.BluetoothAdapter',
    'import android.bluetooth.BluetoothManager',
    'import android.content.Context',
    'import android.os.Bundle',
    'import android.widget.Toast',
    '',
    'class MainActivity : Activity() {',
    '    override fun onCreate(savedInstanceState: Bundle?) {',
    '        super.onCreate(savedInstanceState)',
    '        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager',
    '        val bt = bm.adapter',
    '        setContentView(android.view.View(this))',
    '        if (bt == null || !bt.isEnabled) {',
    '            Toast.makeText(this, "Bluetooth off", Toast.LENGTH_SHORT).show()',
    '        } else {',
    '            Toast.makeText(this, "Bluetooth on: ${bt.name}", Toast.LENGTH_SHORT).show()',
    '        }',
    '    }',
    '}',
]

API_HTML = [
    '<!doctype html>',
    '<html lang="km">',
    '<head>',
    '  <meta charset="utf-8">',
    '  <meta name="viewport" content="width=device-width, initial-scale=1">',
    '  <title>API Client</title>',
    '  <style>',
    '  :root{--accent:#388bfd;--bg:#f4f6fb;--fg:#131a26}',
    '  body{margin:0;font-family:system-ui,sans-serif;background:var(--bg);color:var(--fg);padding:20px}',
    '  .card{background:#fff;border-radius:12px;padding:16px;margin-bottom:12px;box-shadow:0 2px 8px #131a2612}',
    '  textarea{width:100%;min-height:120px;font:14px/1.5 ui-monospace,Menlo,monospace;border:1px solid #d0d7de;border-radius:8px;padding:10px}',
    '  button{font:inherit;padding:12px 18px;border:0;border-radius:10px;background:var(--accent);color:#fff;font-weight:600}',
    '  h2{margin:0 0 8px}',
    '  </style>',
    '</head>',
    '<body>',
    '  <div class="card"><h2>API Client</h2>',
    '    <textarea id="req">GET https://jsonplaceholder.typicode.com/todos/1',
    'Headers:',
    '  Accept: application/json',
    '</textarea>',
    '    <button id="go">Run</button>',
    '  </div>',
    '  <div class="card"><h2>Response</h2><pre id="resp" style="white-space:pre-wrap;font:13px/1.5 ui-monospace,Menlo,monospace">-</pre></div>',
    '  <script>',
    '  document.getElementById("go").onclick = async () => {',
    r'    var raw = document.getElementById("req").value;',
    r'    var lines = raw.split("\\n");',
    r'    var method = "GET", url = "", headers = {};',
    r'    for (var i = 0; i < lines.length; i++) {',
    r'      var ln = lines[i];',
    r'      if (i === 0) { var p = ln.split(/\s+/); method = p[0]; url = p[1] || ""; }',
    r'      else if (ln.startsWith("Headers:")) { /* skip */ }',
    r'      else if (ln.includes(":")) { var k = ln.split(":")[0].trim(); var v = ln.slice(k.length+1).trim(); headers[k] = v; }',
    r'    }',
    r'    var out = document.getElementById("resp");',
    r'    try {',
    r'      var r = await fetch(url, {method:method, headers: headers});',
    r'      var txt = await r.text();',
    r'      out.textContent = "HTTP " + r.status + "\\n" + txt.slice(0, 2000);',
    r'    } catch (e) { out.textContent = "Error: " + e.message; }',
    r'  };',
    '  </script>',
    '</body>',
    '</html>',
]

LOGIN_HTML = [
    '<!doctype html>',
    '<html lang="km">',
    '<head>',
    '  <meta charset="utf-8">',
    '  <meta name="viewport" content="width=device-width, initial-scale=1">',
    '  <title>Login</title>',
    '  <style>',
    '  :root{--accent:#388bfd;--bg:#f4f6fb;--fg:#131a26}',
    'body{margin:0;font-family:system-ui,sans-serif;background:var(--bg);color:var(--fg);display:flex;align-items:center;justify-content:center;min-height:100%}',
    '.card{width:100%;max-width:360px;background:#fff;border-radius:16px;padding:22px;box-shadow:0 8px 24px #131a2612}',
    'h1{text-align:center;margin:0 0 4px;font-size:24px}small{text-align:center;color:#66718a;margin-bottom:16px;display:block}',
    'input{width:100%;padding:12px;border:1px solid #d0d7de;border-radius:10px;font:15px/1.4 system-ui;margin-bottom:10px;background:#fff;color:#131a26}',
    'button{width:100%;padding:13px;border:0;border-radius:10px;background:var(--accent);color:#fff;font-weight:600;font-size:16px;margin-top:6px}',
    '.tab{display:flex;border-bottom:1px solid #d0d7de;margin-bottom:14px}',
    '.tab button{flex:1;border:0;background:#fff;font:inherit;padding:10px;border-radius:10px 10px 0 0;color:#66718a}',
    '.tab button.on{background:#fff;color:var(--accent);font-weight:700;border-bottom:2px solid var(--accent)}',
    '  </style>',
    '</head>',
    '<body>',
    '  <div class="card">',
    '    <div class="tab" id="tabbar"><button data-tab="login" class="on">Login</button><button data-tab="register">Register</button></div>',
    '    <h1 id="formTitle">Login</h1><small id="formSub">Email + password</small>',
    '    <form id="form"></form>',
    '    <p id="msg" style="color:#8b949e;font-size:13px;min-height:18px"></p>',
    '  </div>',
    '  <script>',
    '(function(){',
    '  var tab = "login";',
    '  function show(t){',
    '    tab = t;',
    '    var bars = document.querySelectorAll(".tab button");',
    '    for (var i=0;i<bars.length;i++){',
    '      bars[i].classList.toggle("on", bars[i].dataset.tab===t);',
    '    }',
    '    document.getElementById("formTitle").textContent = t==="login"?"Login":"Register new";',
    '    document.getElementById("formSub").textContent = t==="login"?"Email + password":"Name + email + password";',
    '    var form = document.getElementById("form");',
    '    form.innerHTML = "";',
    '    var fields;',
    '    if (t==="login"){',
    '      fields = [',
    '        ["input","email","email","email","required"],',
    '        ["input","pass","password","password","required"],',
    '        ["button","submit","Submit"]',
    '      ];',
    '    } else {',
    '      fields = [',
    '        ["input","name","text","Name","required"],',
    '        ["input","email","email","email","required"],',
    '        ["input","pass","password","password","required"],',
    '        ["button","submit","Submit"]',
    '      ];',
    '    }',
    '    for (var i=0;i<fields.length;i++){',
    '      var f = fields[i];',
    '      var el = document.createElement(f[0]);',
    '      el.id = f[1];',
    '      el.type = f[0]==="button" ? "submit" : f[2];',
    '      if (f[1]!=="submit") el.placeholder = f[3];',
    '      if (f[4]) el.setAttribute("required","");',
    '      if (f[0]==="button") el.textContent = f[3];',
    '      form.appendChild(el);',
    '    }',
    '    document.getElementById("msg").textContent = "";',
    '  }',
    '  document.querySelectorAll(".tab button").forEach(function(b){',
    '    b.addEventListener("click", function(){show(b.dataset.tab);});',
    '  });',
    '  document.getElementById("form").addEventListener("submit", function(e){',
    '    e.preventDefault();',
    '    var email = document.getElementById("email").value;',
    '    var msg = document.getElementById("msg");',
    '    msg.textContent = "You submitted " + (tab==="login"?"login":"register") + " with " + email;',
    '    msg.style.color = "#2f6df6";',
    '  });',
    '  show(tab);',
    '})();',
    '  </script>',
    '</body>',
    '</html>',
]

DB_KT = [
    'package org.pyapp.demo',
    '',
    'import android.app.Activity',
    'import android.database.sqlite.SQLiteDatabase',
    'import android.os.Bundle',
    'import android.widget.TextView',
    '',
    'class MainActivity : Activity() {',
    '    override fun onCreate(savedInstanceState: Bundle?) {',
    '        super.onCreate(savedInstanceState)',
    '        val open = SQLiteDatabase.openOrCreateDatabase(',
    '            java.io.File(filesDir, "demo.db"), null)',
    '        open.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY, text TEXT)")',
    '        open.execSQL("INSERT INTO notes (text) VALUES (\'Note #1\')")',
    '        open.execSQL("INSERT INTO notes (text) VALUES (\'Note #2\')")',
    '        val cur = open.rawQuery("SELECT id, text FROM notes ORDER BY id", null)',
    '        val sb = StringBuilder()',
    '        sb.append("All notes (").append(cur.count).append("):\n")',
    '        while (cur.moveToNext()) {',
    '            sb.append("  #").append(cur.getInt(0)).append(" ").append(cur.getString(1)).append("\n")',
    '        }',
    '        cur.close()',
    '        open.close()',
    '        val tv = TextView(this).apply { text = sb.toString() }',
    '        setContentView(tv)',
    '    }',
    '}',
]

NOTIFY_KT = [
    'package org.pyapp.demo',
    '',
    'import android.app.NotificationChannel',
    'import android.app.NotificationManager',
    'import android.app.PendingIntent',
    'import android.content.Intent',
    'import android.os.Build',
    'import android.os.Bundle',
    'import android.widget.Button',
    'import android.widget.LinearLayout',
    'import androidx.core.app.NotificationCompat',
    '',
    'class MainActivity : android.app.Activity() {',
    '    override fun onCreate(savedInstanceState: Bundle?) {',
    '        super.onCreate(savedInstanceState)',
    '        val lm = LinearLayout(this).apply {',
    '            orientation = LinearLayout.VERTICAL',
    '            setPadding(40, 120, 40, 40)',
    '        }',
    '        val btn = Button(this).apply {',
    '            text = "Show notification"',
    '            setOnClickListener {',
    '                val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager',
    '                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {',
    '                    val ch = NotificationChannel("demo", "Demo", NotificationManager.IMPORTANCE_DEFAULT)',
    '                    nm.createNotificationChannel(ch)',
    '                }',
    '                val intent = Intent(this, MainActivity::class.java)',
    '                val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)',
    '                val n = NotificationCompat.Builder(this, "demo").apply {',
    '                    setSmallIcon(android.R.drawable.ic_dialog_info)',
    '                    setContentTitle("Hello 👋")',
    '                    setContentText("Notification from your app")',
    '                    setContentIntent(pi)',
    '                    setAutoCancel(true)',
    '                }.build()',
    '                nm.notify(1, n)',
    '            }',
    '        }',
    '        lm.addView(btn)',
    '        setContentView(lm)',
    '    }',
    '}',
]

MULTI_KT = [
    'package org.pyapp.demo',
    '',
    'import android.app.Activity',
    'import android.content.Intent',
    'import android.os.Bundle',
    'import android.widget.Button',
    'import android.widget.LinearLayout',
    'import android.widget.TextView',
    '',
    'class MainActivity : Activity() {',
    '    override fun onCreate(savedInstanceState: Bundle?) {',
    '        super.onCreate(savedInstanceState)',
    '        val root = LinearLayout(this).apply {',
    '            orientation = LinearLayout.VERTICAL',
    '            setPadding(24, 80, 24, 24)',
    '        }',
    '        root.addView(TextView(this).apply {',
    '            text = "Hello 👋"',
    '            setPadding(0, 0, 0, 24)',
    '        })',
    '        root.addView(Button(this).apply {',
    '            text = "Go to Screen 2"',
    '            setOnClickListener { startActivity(Intent(this@MainActivity, Screen2::class.java)) }',
    '        })',
    '        root.addView(Button(this).apply {',
    '            text = "Go to Screen 3"',
    '            setOnClickListener { startActivity(Intent(this@MainActivity, Screen3::class.java)) }',
    '        })',
    '        setContentView(root)',
    '    }',
    '}',
    '',
    'class Screen2 : android.app.Activity() {',
    '    override fun onCreate(savedInstanceState: Bundle?) {',
    '        super.onCreate(savedInstanceState)',
    '        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }',
    '        root.addView(TextView(this).apply { text = "Screen 2"; setPadding(40, 120, 40, 40) })',
    '        root.addView(Button(this).apply { text = "Back"; setOnClickListener { finish() } })',
    '        setContentView(root)',
    '    }',
    '}',
    '',
    'class Screen3 : android.app.Activity() {',
    '    override fun onCreate(savedInstanceState: Bundle?) {',
    '        super.onCreate(savedInstanceState)',
    '        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }',
    '        root.addView(TextView(this).apply { text = "Screen 3"; setPadding(40, 120, 40, 40) })',
    '        root.addView(Button(this).apply { text = "Back"; setOnClickListener { finish() } })',
    '        setContentView(root)',
    '    }',
    '}',
]

OFFLINE_HTML = [
    '<!doctype html>',
    '<html lang="km">',
    '<head>',
    '  <meta charset="utf-8">',
    '  <meta name="viewport" content="width=device-width, initial-scale=1">',
    '  <title>Offline App</title>',
    '  <style>',
    '  body{margin:0;font-family:system-ui,sans-serif;background:#0d1117;color:#e6edf3;display:flex;align-items:center;justify-content:center;min-height:100%}',
    '.card{text-align:center;padding:24px;border-radius:16px;background:#161b22;width:100%;max-width:340px}',
    'h1{font-size:26px;margin:0 0 8px;color:#fff}',
    'p{color:#8b949e}',
    '  </style>',
    '</head>',
    '<body>',
    '  <div class="card">',
    '    <h1>Offline App</h1>',
    '    <p>This app works without internet — data stays on device.</p>',
    '    <p>You can use it anywhere.</p>',
    '  </div>',
    '</body>',
    '</html>',
]

# ---------------------------------------------------------------------------
# BUILD TPL ENTRIES
# ---------------------------------------------------------------------------

def tpl_entry(key, label, desc, main_file, main_value, extra):
    lines = []
    lines.append('    ' + key + ': {')
    lines.append("      label: '" + label + "',")
    lines.append("      desc: '" + desc + "',")
    lines.append('      files: function () {')
    lines.append('        return {')
    # main_value is a complete JS string literal (with quotes) from q()
    lines.append("          '" + main_file + "': " + main_value + ',')
    for fname, val in extra:
        lines.append("          '" + fname + "': " + val + ',')
    lines.append("          'README.md': readme('" + label + "')")
    lines.append('        };')
    lines.append('      }')
    lines.append('    },')
    return '\n'.join(lines) + '\n'

out = []
out.append(tpl_entry('hello', 'សួស្តី ពិភព', 'Hello World native',
                     'MainActivity.kt', q(HELL_OKT), []))
out.append(tpl_entry('camera', 'Camera App', 'Camera + runtime perms',
                     'MainActivity.kt', q(CAMERA_KT), []))
out.append(tpl_entry('bluetooth', 'Bluetooth Scanner', 'Bluetooth scan',
                     'MainActivity.kt', q(BLUE_KT), []))
out.append(tpl_entry('api_client', 'API Client', 'HTTP GET/POST',
                     'index.html', q(API_HTML),
                     [('style.css', "''"), ('app.js', "''")]))
out.append(tpl_entry('login', 'Login App', 'Login/register form',
                     'index.html', q(LOGIN_HTML),
                     [('style.css', "''"), ('app.js', "''")]))
out.append(tpl_entry('database', 'Database App', 'SQLite on device',
                     'MainActivity.kt', q(DB_KT), []))
out.append(tpl_entry('notification', 'Notification App', 'Show notification',
                     'MainActivity.kt', q(NOTIFY_KT), []))
out.append(tpl_entry('multi_screen', 'Multi-screen App', '3 screens + navigation',
                     'MainActivity.kt', q(MULTI_KT), []))
out.append(tpl_entry('offline', 'Offline App', 'No internet',
                     'index.html', q(OFFLINE_HTML),
                     [('style.css', "''"), ('app.js', "''")]))

result = ''.join(out)
open(os.path.join(HERE, 'new_templates.js.txt'), 'w', encoding='utf-8').write(result)
print('generated', len(result), 'bytes')
