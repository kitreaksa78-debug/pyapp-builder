package com.umbra.poolgod;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

public class MainActivity extends Activity {
    static { System.loadLibrary("umbra_engine"); }

    /** Returns a human-readable status line; never throws for expected failures. */
    public native String applyLongLine(String packageName);
    public native String restoreLongLine();

    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        EditText pkg = findViewById(R.id.edit_package);
        Button btnHack = findViewById(R.id.btn_hack);
        Button btnRestore = findViewById(R.id.btn_restore);
        status = findViewById(R.id.status_text);

        btnHack.setOnClickListener(v -> runNative(() -> applyLongLine(pkg.getText().toString().trim())));
        btnRestore.setOnClickListener(v -> runNative(this::restoreLongLine));
    }

    private void runNative(java.util.function.Supplier<String> job) {
        new Thread(() -> {
            String result = job.get();
            runOnUiThread(() -> status.setText("Status: " + result));
        }).start();
    }
}
