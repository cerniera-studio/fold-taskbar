package com.cerniera.stage;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/** One page whose buttons change in place, as an app's own do: "clear", "corner", "tabs", "list". Every tap is logged. */
public class Stage extends Activity {
    private FrameLayout root;
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFFF2EFE8);
        setContentView(root);
        show(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); show(i); }
    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private Button button(String name) {
        Button b = new Button(this);
        b.setText(name);
        b.setOnClickListener(v -> Log.i("Stage", "tapped " + name));
        return b;
    }
    private void show(Intent i) {
        String page = i.getStringExtra("page") == null ? "clear" : i.getStringExtra("page");
        root.removeAllViews();
        if (page.equals("corner")) {
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(72), dp(72), Gravity.TOP | Gravity.START);
            // Centred where the test says, in the screen's own pixels
            int[] at = new int[2]; root.getLocationOnScreen(at);
            p.leftMargin = i.getIntExtra("x", 0) - at[0] - dp(36); p.topMargin = i.getIntExtra("y", 0) - at[1] - dp(36);
            root.addView(button("corner"), p);
        } else if (page.equals("tabs")) {
            LinearLayout row = new LinearLayout(this);
            for (int k = 0; k < 5; k++) row.addView(button("tab" + k), new LinearLayout.LayoutParams(0, -1, 1f));
            int[] at = new int[2]; root.getLocationOnScreen(at);
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, dp(80), Gravity.TOP);
            p.topMargin = i.getIntExtra("y", 0) - at[1] - dp(40);
            root.addView(row, p);
        } else if (page.equals("list")) {
            ScrollView s = new ScrollView(this);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            for (int k = 0; k < 60; k++) col.addView(button("row" + k), new LinearLayout.LayoutParams(-1, dp(64)));
            s.addView(col);
            root.addView(s, new FrameLayout.LayoutParams(-1, -1));
        }
        Log.i("Stage", "page " + page);
    }
}
