package org.pyapp.errdemo;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int answer = "not a number";
        TextView view = new TextView(this);
        view.setText("ErrDemo " + answer);
        setContentView(view);
    }
}
