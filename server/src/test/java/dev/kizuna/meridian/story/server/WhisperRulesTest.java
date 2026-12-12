package dev.kizuna.meridian.story.server;

import dev.kizuna.meridian.story.server.WhisperRules.Cadence;
import dev.kizuna.meridian.story.server.WhisperRules.Flat;
import dev.kizuna.meridian.story.server.WhisperRules.Mood;
import dev.kizuna.meridian.story.server.WhisperRules.Part;
import dev.kizuna.meridian.story.server.WhisperRules.Role;
import dev.kizuna.meridian.story.server.WuxiaRules.Band;
import org.junit.Test;
import static org.junit.Assert.*;

public final class WhisperRulesTest {
    private static final double TINY = 1e-9;

    @Test
    public void moodAndPartingFollowTheBand() {
        assertEquals(Mood.PRAISE, Mood.of(Band.CHIVALROUS));
        assertEquals(Mood.PRAISE, Mood.of(Band.UPRIGHT));
        assertEquals(Mood.PLAIN, Mood.of(Band.NEUTRAL));
        assertEquals(Mood.DREAD, Mood.of(Band.CROOKED));
        assertEquals(Mood.DREAD, Mood.of(Band.RUTHLESS));
        for (Band band : Band.values()) {
            assertEquals(band == Band.RUTHLESS ? Part.HURRY : Part.CALM, Part.of(band));
        }
    }

    @Test
    public void everyoneTalksPeeksAndPartsInOrderWithoutOverlap() {
        for (Band band : Band.values()) {
            var script = WhisperRules.script(band);
            for (Role role : Role.values()) {
                var own = script.cues().stream().filter(cue -> cue.role() == role).toList();
                assertEquals(band + " " + role, 3, own.size());
                assertEquals("两人同一刻开口", 0, own.get(0).at());
                assertTrue("话没说完就偷看", own.get(1).at() >= Mood.of(band).length);
                assertTrue("没看完就散开", own.get(2).at() > own.get(1).at() + 30);
                assertEquals("两人先后散开", script.partAt() + (role == Role.HEAR ? WhisperRules.PART_LAG : 0),
                        own.get(2).at());
                assertEquals("两人在玩家两侧，偷看各用一段",
                        role == Role.HEAR ? "whisper_peek" : "whisper_peek_tell", own.get(1).gesture());
            }
            assertEquals(script.partAt() + WhisperRules.PART_LAG + Part.of(band).length,
                    script.length());
        }
    }

    @Test
    public void tellerStandsLeftAndBothOpenTowardThePlayer() {
        // 玩家朝南看（+z），右手边是西（-x）。
        var stance = WhisperRules.stance(new Flat(0, 0), new Flat(0, 8));
        assertEquals(-WhisperRules.GAP, stance.hearer().x(), TINY);
        assertEquals(8, stance.hearer().z(), TINY);
        assertTrue("说的人没朝着听的人", stance.tellerFacing().x() < -0.8);
        assertTrue("听的人没朝着说的人", stance.hearerFacing().x() > 0.8);
        assertEquals("没朝玩家外撇三十度", -0.5, stance.tellerFacing().z(), TINY);
        assertEquals("没朝玩家外撇三十度", -0.5, stance.hearerFacing().z(), TINY);
        assertEquals(1, Math.hypot(stance.tellerFacing().x(), stance.tellerFacing().z()), TINY);
        // 玩家（正北）在说的人右手边、听的人左手边：面朝 (x, z) 时右手边是 (-z, x)。
        assertTrue("玩家不在说的人右边", rightward(stance.tellerFacing(), new Flat(0, -1)) > 0);
        assertTrue("玩家不在听的人左边", rightward(stance.hearerFacing(), new Flat(0, -1)) < 0);
        assertThrows(IllegalArgumentException.class, () -> WhisperRules.stance(new Flat(1, 1), new Flat(1, 1)));
    }

    private static double rightward(Flat facing, Flat toward) {
        return -facing.z() * toward.x() + facing.x() * toward.z();
    }

    @Test
    public void famousPeopleAreWhisperedAboutMoreOften() {
        assertTrue(Cadence.of(2).cooldown < Cadence.of(1).cooldown);
        assertTrue(Cadence.of(1).cooldown < Cadence.of(0).cooldown);
        var famous = Cadence.of(2);
        assertTrue(famous.due(0, -1, 0));
        assertFalse("掷不中也起头", famous.due(0, -1, famous.chance));
        assertFalse("冷却里又起头", famous.due(100 + famous.cooldown - 1, 100, 0));
        assertTrue(famous.due(100 + famous.cooldown, 100, 0));
    }
}
