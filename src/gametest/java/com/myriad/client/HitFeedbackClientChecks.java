package com.myriad.client;

import com.myriad.network.payload.HitFeedbackPayload;
import com.myriad.network.payload.HitFeedbackPayload.Contact;
import com.myriad.network.payload.HitFeedbackPayload.Strength;
import com.myriad.network.payload.HitFeedbackPayload.Target;

final class HitFeedbackClientChecks {
    static void verify(ClientAssertions checks) {
        var weak = new HitFeedbackPayload(Target.HERO, Contact.HIT, false, Strength.WEAK);
        var critical = new HitFeedbackPayload(Target.HERO, Contact.BLOCK, true, Strength.DIRECT);
        var broken = new HitFeedbackPayload(Target.HERO, Contact.BREAK, false, Strength.DIRECT);
        var ordinary = new HitFeedbackPayload(Target.HERO, Contact.HIT, false, Strength.DIRECT);
        try {
            HitFeedback.reset();
            HitFeedback.show(critical, 0);
            HitFeedback.show(ordinary, 100_000_000L);
            HitFeedback.show(weak, 200_000_000L);
            checks.assertTrue(HitFeedback.current(259_999_999L) == critical && HitFeedback.current(260_000_000L) == null,
                    "Ordinary hits and poison do not replace or extend a critical shield contact");
            HitFeedback.show(ordinary, 300_000_000L);
            HitFeedback.show(broken, 350_000_000L);
            checks.assertTrue(HitFeedback.current(569_999_999L) == broken && HitFeedback.current(570_000_000L) == null,
                    "A break upgrades a hit and expires after 220 ms");
            HitFeedback.show(weak, 600_000_000L);
            HitFeedback.show(ordinary, 610_000_000L);
            checks.assertTrue(HitFeedback.current(610_000_000L) == ordinary, "Direct contact supersedes a weak pulse");
            HitFeedback.reset();
            checks.assertTrue(HitFeedback.current(611_000_000L) == null, "Reset discards all pending markers");
            HitFeedback.receive(broken);
            checks.assertTrue(HitFeedback.current(System.nanoTime()) == null, "No player session, no marker");
        } finally {
            HitFeedback.reset();
        }
    }
}
