package app.cetpractice.study;

import android.content.Context;
import android.content.res.ColorStateList;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Locale;
import java.util.function.IntConsumer;

final class ListeningPlayer implements AutoCloseable {
    private static final float[] SPEEDS = {.75f, 1f, 1.25f, 1.5f};

    private final AudioManager audio;
    private final AudioFocusRequest focus;
    private final MediaPlayer player;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final IntConsumer remember;
    private final JSONArray cues;

    private boolean ready;
    private boolean failed;
    private boolean closed;
    private boolean scrubbing;
    private boolean focused;
    private int speed = 1;
    private int positionOnOpen;
    private Button play;
    private Button backward;
    private Button forward;
    private Button speedButton;
    private SeekBar seek;
    private TextView clock;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!ready || closed) return;
            if (!scrubbing) update();
            if (player.isPlaying()) handler.postDelayed(this, 300);
        }
    };

    ListeningPlayer(Context context, File file, JSONArray cues, int position, IntConsumer remember) {
        this.cues = cues;
        this.remember = remember;
        positionOnOpen = position;
        audio = context.getSystemService(AudioManager.class);
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build();
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(change -> {
                    if (change < 0) pause();
                }, handler)
                .build();
        player = new MediaPlayer();
        player.setAudioAttributes(attributes);
        player.setOnPreparedListener(media -> {
            ready = true;
            int resume = Math.min(positionOnOpen, player.getDuration());
            if (resume > 0) player.seekTo(resume);
            update();
        });
        player.setOnSeekCompleteListener(media -> { if (!scrubbing) update(); });
        player.setOnCompletionListener(media -> pause());
        player.setOnErrorListener((media, what, extra) -> {
            ready = false;
            failed = true;
            releaseFocus();
            update();
            return true;
        });
        try {
            player.setDataSource(file.getAbsolutePath());
            player.prepareAsync();
        } catch (IOException | IllegalArgumentException error) {
            failed = true;
        }
    }

    void attach(StudyUi ui, LinearLayout panel) {
        clock = ui.label("准备音频…");
        clock.setGravity(android.view.Gravity.END);
        ui.add(panel, clock);
        seek = new SeekBar(ui.activity);
        seek.setContentDescription("听力播放进度");
        seek.setProgressTintList(ColorStateList.valueOf(ui.accent));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(ui.border));
        seek.setThumbTintList(ColorStateList.valueOf(ui.accent));
        seek.setMinimumHeight(ui.dp(40));
        ui.add(panel, seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (!user || !ready) return;
                clock.setText(timeLabel(value, player.getDuration()));
                if (!scrubbing) jump(value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { scrubbing = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                scrubbing = false;
                jump(bar.getProgress());
            }
        });
        LinearLayout actions = ui.row();
        backward = ui.button("−10 秒", false, () -> jump(player.getCurrentPosition() - 10_000));
        play = ui.button("播放", true, this::toggle);
        forward = ui.button("+10 秒", false, () -> jump(player.getCurrentPosition() + 10_000));
        speedButton = ui.button("1×", false, () -> ui.sheet("播放速度", (dialog, list) -> {
            for (int i = 0; i < SPEEDS.length; i++) {
                int index = i;
                ui.stacked(list, ui.button(speedLabel(i), i == speed, () -> {
                    speed = index;
                    if (ready && player.isPlaying()) player.setPlaybackParams(player.getPlaybackParams().setSpeed(SPEEDS[speed]));
                    update();
                    dialog.dismiss();
                }), i == 0 ? 0 : 8);
            }
        }));
        Button[] buttons = {backward, play, forward, speedButton};
        for (int i = 0; i < buttons.length; i++) {
            if (i > 0) ui.gap(actions, 6);
            ui.weight(actions, buttons[i]);
        }
        ui.add(panel, actions);
        if (cues.length() > 0) ui.stacked(panel, ui.button("跳转篇目", false,
                () -> ui.sheet("听力篇目", (dialog, list) -> {
                    for (int i = 0; i < cues.length(); i++) {
                        JSONObject cue = cues.optJSONObject(i);
                        if (cue == null) continue;
                        int at = (int) (cue.optDouble("start", 0) * 1_000);
                        String title = "第 " + cue.optInt("number") + " 篇 · "
                                + cue.optInt("from") + "–" + cue.optInt("to") + " 题  ·  " + format(at);
                        ui.stacked(list, ui.button(title, false, () -> {
                            jump(at);
                            dialog.dismiss();
                        }), i == 0 ? 0 : 8);
                    }
                })), 8);
        update();
    }

    private void update() {
        if (seek == null || closed) return;
        seek.setEnabled(ready);
        play.setEnabled(ready);
        backward.setEnabled(ready);
        forward.setEnabled(ready);
        speedButton.setEnabled(ready);
        if (!ready) {
            clock.setText(failed ? "无法播放这份音频" : "准备音频…");
            return;
        }
        int position = player.getCurrentPosition();
        int length = player.getDuration();
        if (length <= 0) return;
        seek.setMax(length);
        seek.setProgress(position);
        clock.setText(timeLabel(position, length));
        play.setText(player.isPlaying() ? "暂停" : "播放");
        speedButton.setText(speedLabel(speed));
    }

    private void toggle() {
        if (!ready || closed) return;
        if (player.isPlaying()) {
            pause();
            return;
        }
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
        focused = true;
        if (player.getCurrentPosition() >= player.getDuration()) player.seekTo(0);
        player.start();
        player.setPlaybackParams(player.getPlaybackParams().setSpeed(SPEEDS[speed]));
        handler.removeCallbacks(tick);
        tick.run();
    }

    private void jump(int position) {
        if (!ready || closed) return;
        int bounded = Math.max(0, Math.min(player.getDuration(), position));
        player.seekTo(bounded);
        remember.accept(bounded);
        clock.setText(timeLabel(bounded, player.getDuration()));
    }

    void pause() {
        if (closed) return;
        if (ready) {
            if (player.isPlaying()) player.pause();
            remember.accept(player.getCurrentPosition());
        }
        handler.removeCallbacks(tick);
        releaseFocus();
        update();
    }

    private void releaseFocus() {
        if (focused) {
            focused = false;
            audio.abandonAudioFocusRequest(focus);
        }
    }

    private static String speedLabel(int index) {
        return index == 1 ? "1×" : Float.toString(SPEEDS[index]) + "×";
    }

    private static String format(int ms) {
        long seconds = Math.max(0, ms) / 1_000;
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static String timeLabel(int ms, int duration) {
        return String.format(Locale.ROOT, "%s / %s", format(ms), format(duration));
    }

    @Override public void close() {
        pause();
        closed = true;
        player.release();
    }
}
