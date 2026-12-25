package com.myriad.game.hero.jie;

import com.myriad.game.ModState;
import com.myriad.game.training.TrainingMode;

/** GameTests run on the server thread and can overlap when selected by myriad:jie_*. */
final class JieTrainingScope implements AutoCloseable {
    private static int active;
    private static boolean enabled, training, noMana, noCooldown;
    private boolean closed;

    JieTrainingScope() {
        if (active++ == 0) {
            enabled = ModState.isEnabled();
            training = TrainingMode.isEnabled();
            noMana = TrainingMode.isNoMana();
            noCooldown = TrainingMode.isNoCooldown();
            ModState.setEnabled(true);
            TrainingMode.setEnabled(true);
            TrainingMode.setNoMana(false);
            TrainingMode.setNoCooldown(false);
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (--active == 0) {
            TrainingMode.setNoMana(noMana);
            TrainingMode.setNoCooldown(noCooldown);
            TrainingMode.setEnabled(training);
            ModState.setEnabled(enabled);
        }
    }
}
