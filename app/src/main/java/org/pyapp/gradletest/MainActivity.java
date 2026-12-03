package org.pyapp.gradletest;

public class MainActivity extends android.app.Activity {
    @Override
    protected void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        android.widget.TextView tv = new android.widget.TextView(this);
        tv.setText("Gradle 9.3.1 + AGP 9.1.1 OK");
        setContentView(tv);
    }
}
