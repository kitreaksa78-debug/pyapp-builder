import os
HERE = os.path.dirname(os.path.abspath(__file__))
src = open(os.path.join(HERE, 'ide.js'), encoding='utf-8').read()

# Guard: ide.js ឥឡូវមាន template/UI ថ្មី (NDK, Problems, artifact) ដែល script នេះ
# មិនស្គាល់ — ការរត់វាលើ file នេះនឹងលុបការកែទាំងនោះដោយស្ងាត់។ បដិសេធជាជាងបំផ្លាញ។
if 'TPL.ndk' in src or 'renderProblems' in src:
    raise SystemExit(
        'build_ide.py: ide.js មានការកែថ្មី (NDK/Problems/artifact) — បដិសេធរត់.\n'
        'កែ gen_templates.py/build_ide.py ជាមុន រួច git checkout -- ide.js សិន។')
nt = open(os.path.join(HERE, 'new_templates.js.txt'), encoding='utf-8').read().rstrip('\n') + '\n'

NL = '\n'

# 1. Replace PERMS block
ps = src.index('  var PERMS = ')
pe = src.index('];\n', ps) + len('];')
NEW = (
    "  var PERMS = [['INTERNET','Internet'],['ACCESS_NETWORK_STATE','Network state'],"
    "['ACCESS_WIFI_STATE','Wi-Fi state'],['CHANGE_WIFI_STATE','Change Wi-Fi'],"
    "['CHANGE_NETWORK_STATE','Change network'],['NEARBY_WIFI_DEVICES','Nearby Wi-Fi (API 33+)'],"
    "['BLUETOOTH','Bluetooth'],['BLUETOOTH_ADMIN','Bluetooth admin'],"
    "['BLUETOOTH_CONNECT','Connect Bluetooth'],['BLUETOOTH_SCAN','Scan Bluetooth'],"
    "['BLUETOOTH_ADVERTISE','Advertise Bluetooth'],"
    "['ACCESS_FINE_LOCATION','GPS location (fine)'],['ACCESS_COARSE_LOCATION','Coarse location'],"
    "['ACCESS_BACKGROUND_LOCATION','Background location'],"
    "['CAMERA','Camera'],['RECORD_AUDIO','Record audio'],"
    "['READ_EXTERNAL_STORAGE','Read storage'],['WRITE_EXTERNAL_STORAGE','Write storage'],"
    "['READ_MEDIA_IMAGES','Read images'],['READ_MEDIA_VIDEO','Read video'],"
    "['READ_MEDIA_AUDIO','Read audio'],['MANAGE_EXTERNAL_STORAGE','Manage all storage'],"
    "['POST_NOTIFICATIONS','Notifications (API 33+)'],['WAKE_LOCK','Wake lock'],"
    "['VIBRATE','Vibrate'],['FLASHLIGHT','Flashlight'],"
    "['READ_PHONE_STATE','Phone state'],['READ_PRIVILEGED_PHONE_STATE','Phone state (privileged)'],"
    "['CALL_PHONE','Call phone'],['ANSWER_PHONE_CALLS','Answer calls'],"
    "['READ_CALL_LOG','Read call log'],['WRITE_CALL_LOG','Write call log'],"
    "['ADD_VOICEMAIL','Add voicemail'],['USE_SIP','Use SIP'],"
    "['PROCESS_OUTGOING_CALLS','Process outgoing calls'],"
    "['READ_SMS','Read SMS'],['SEND_SMS','Send SMS'],['WRITE_SMS','Write SMS'],"
    "['READ_CONTACTS','Read contacts'],['WRITE_CONTACTS','Write contacts'],"
    "['GET_ACCOUNTS','Get accounts'],"
    "['READ_CALENDAR','Read calendar'],['WRITE_CALENDAR','Write calendar'],"
    "['SCHEDULE_EXACT_ALARM','Schedule exact alarm'],['USE_EXACT_ALARM','Use exact alarm'],"
    "['ACTIVITY_RECOGNITION','Activity recognition'],['BODY_SENSORS','Body sensors'],"
    "['BODY_SENSORS_BACKGROUND','Body sensors (bg)'],"
    "['NFC','NFC'],['NFC_TRANSACTION_ITEM','NFC transaction'],['NFC_HANDLES','NFC handles'],"
    "['REQUEST_IGNORE_BATTERY_OPTIMIZATIONS','Ignore battery optimization'],"
    "['FOREGROUND_SERVICE','Foreground service'],['FOREGROUND_SERVICE_CAMERA','FGS Camera'],"
    "['FOREGROUND_SERVICE_MICROPHONE','FGS Microphone'],['FOREGROUND_SERVICE_LOCATION','FGS Location'],"
    "['FOREGROUND_SERVICE_HEALTH','FGS Health'],['FOREGROUND_SERVICE_MEDIA_PLAYBACK','FGS Media'],"
    "['FOREGROUND_SERVICE_PHONE_CALL','FGS Phone call'],"
    "['FOREGROUND_SERVICE_SPECIAL_USE','FGS Special use'],['FOREGROUND_SERVICE_DATA_SYNC','FGS Data sync'],"
    "['FOREGROUND_SERVICE_CONNECTED_DEVICE','FGS Connected device'],"
    "['SYSTEM_ALERT_WINDOW','Show over other apps'],"
    "['PACKAGE_USAGE_STATS','Usage stats'],['QUERY_ALL_PACKAGES','Query all packages'],"
    "['READ_APP_SERVICES','Read app services'],"
    "['REQUEST_INSTALL_PACKAGES','Request install packages'],"
    "['BIND_NOTIFICATION_LISTENER_SERVICE','Bind notification listener'],"
    "['CaptivePortal','Captive portal'],['INSTALL_LOCATION','Install location'],"
    "['INSTALL_PACKAGES','Install packages'],['DELETE_PACKAGES','Delete packages'],"
    "['READ_PRIVILEGED_PHONE_STATE','Read privileged phone state']];"
)
src = src[:ps] + NEW + src[pe:]

# 2. Replace newProject function
nps = src.index('function newProject(key) {')
npe = src.index(NL + '  }\n', nps) + len(NL + '  }\n')
NP = (
    "function newProject(key) {"
    + NL + "    var tpl = TPL[key] || TPL.webview;"
    + NL + "    state.files = tpl.files();"
    + NL + "    state.folders = [];"
    + NL + "    state.open = [];"
    + NL + "    state.active = '';"
    + NL + "    state.name = key === 'webview' ? 'My App' : tpl.label;"
    + NL + "    var nat = {kotlin:'kotlin', java:'java', hello:'kotlin', camera:'kotlin',"
    + NL + "      bluetooth:'kotlin', database:'kotlin', notification:'kotlin', multi_screen:'kotlin'};"
    + NL + "    state.build.mode = nat[key] ? nat[key] : 'webview';"
    + NL + "    if (state.build.mode === 'kotlin' || state.build.mode === 'java') {"
    + NL + "      var src = state.build.mode === 'kotlin' ? 'MainActivity.kt' : 'MainActivity.java';"
    + NL + "      if (state.files[src]) state.files[src] = state.files[src].replace('org.pyapp.demo', state.pkg);"
    + NL + "      ['Screen2.kt','Screen3.kt'].forEach(function (f) {"
    + NL + "        if (state.files[f]) state.files[f] = state.files[f].replace('org.pyapp.demo', state.pkg);"
    + NL + "      });"
    + NL + "    }"
    + NL + "    if (monacoReady) {"
    + NL + "      Object.keys(models).forEach(function (k) { try { models[k].dispose(); } catch (e) {} });"
    + NL + "    }"
    + NL + "    models = {};"
    + NL + "    persist(true);"
    + NL + "    refreshAll();"
    + NL + "    var firstFile = state.build.mode === 'kotlin' ? 'MainActivity.kt' :"
    + NL + "      (state.build.mode === 'java' ? 'MainActivity.java' : 'index.html');"
    + NL + "    if (state.files[firstFile]) openFile(firstFile);"
    + NL + "    else { var keys = Object.keys(state.files).sort(); if (keys[0]) openFile(keys[0]); }"
    + NL + "    renderPreview();"
    + NL + "  }"
)
src = src[:nps] + NP + src[npe:]

# 3. Insert new templates before TPL close (before '  var state = {')
tstart = src.index('var TPL = {')
nend = src.index("readme('Notes')", tstart)
vstart = src.index(NL + '  var state = {', nend)
# TPL close '  };' is 5 chars before vstart (space space } ; newline)
start = vstart - 5
assert src[start:start+4] == '  };', f'bad: {repr(src[start:start+8])}'
out = src[:start] + ',\n' + nt + src[start:]

open(os.path.join(HERE, 'ide.js'), 'w', encoding='utf-8').write(out)
print('WROTE', len(out), 'bytes')
print('TPL close at', start)
