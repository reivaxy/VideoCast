package fr.reivaxy.cast;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;

import androidx.lifecycle.Lifecycle;
import androidx.media3.ui.PlayerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class BackgroundScreenTest {

    @Test
    public void pausedScreenIsBlackAndForegroundRestoresPlayer() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.moveToState(Lifecycle.State.STARTED);
            scenario.onActivity(activity -> {
                View cover = activity.findViewById(R.id.backgroundCover);
                PlayerView playerView = activity.findViewById(R.id.playerView);
                assertEquals(View.VISIBLE, cover.getVisibility());
                assertEquals(Color.BLACK, ((ColorDrawable) cover.getBackground()).getColor());
                assertTrue(cover.getElevation()
                        > activity.findViewById(R.id.fabPickVideo).getElevation());
                assertEquals(View.INVISIBLE, playerView.getVisibility());
                assertFalse(playerView.getPlayer().getPlayWhenReady());
            });

            scenario.moveToState(Lifecycle.State.RESUMED);
            scenario.onActivity(activity -> {
                assertEquals(View.GONE,
                        activity.findViewById(R.id.backgroundCover).getVisibility());
                assertEquals(View.VISIBLE,
                        activity.findViewById(R.id.playerView).getVisibility());
            });
        }
    }
}