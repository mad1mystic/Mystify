package com.mystify.super;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;

/**
 * Mystify core shell.
 *
 * Phase 1 is deliberately thin: a framework-only window with the Karui header,
 * the two telemetry blocks and the three-tab bottom nav. The app list, Shizuku
 * and root force-stop arrive in later phases; this file only wires navigation
 * so the shell behaves like the full app.
 */
public final class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        wireBottomNav();
    }

    private void wireBottomNav() {
        final View main = findViewById(R.id.nav_btn_main);
        final View settings = findViewById(R.id.nav_btn_settings);
        final View statistics = findViewById(R.id.nav_btn_statistics);

        View.OnClickListener listener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                main.setSelected(v == main);
                settings.setSelected(v == settings);
                statistics.setSelected(v == statistics);
            }
        };

        main.setSelected(true);
        main.setOnClickListener(listener);
        settings.setOnClickListener(listener);
        statistics.setOnClickListener(listener);
    }
}
