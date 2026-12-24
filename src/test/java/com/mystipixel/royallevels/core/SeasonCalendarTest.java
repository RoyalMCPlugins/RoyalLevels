package com.mystipixel.royallevels.core;

import com.mystipixel.royallevels.core.SeasonCalendar.Action;
import com.mystipixel.royallevels.core.SeasonCalendar.Entry;
import com.mystipixel.royallevels.core.SeasonCalendar.Started;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SeasonCalendarTest {

    private final Entry winter = new Entry("Winter", 100, 200L);
    private final Entry spring = new Entry("Spring", 300, null);
    private final Entry summer = new Entry("Summer", 500, null);
    private final List<Entry> calendar = List.of(winter, spring, summer);

    private Action at(long now, Started... seasons) {
        return SeasonCalendar.decide(calendar, List.of(seasons), now);
    }

    @Test
    void startsAndEndsOnTime() {
        assertEquals(Action.NOTHING, at(99));
        assertEquals(new Action(winter, false), at(100));
        assertEquals(Action.NOTHING, at(150, new Started("Winter", 100, null)));
        assertEquals(new Action(null, true), at(200, new Started("Winter", 100, null)));
        assertEquals(Action.NOTHING, at(250, new Started("Winter", 100, 200L)));
    }

    @Test
    void aSeasonWithoutAnEndGivesWayToTheNext() {
        Started running = new Started("Spring", 300, null);
        assertEquals(Action.NOTHING, at(499, running));
        assertEquals(new Action(summer, false), at(500, running));
    }

    @Test
    void aSeasonAnAdminEndedEarlyStaysEnded() {
        assertEquals(Action.NOTHING, at(150, new Started("winter", 101, 140L)));
    }

    @Test
    void soDoesOneThatWasStartedByHandBeforeItsDate() {
        assertEquals(Action.NOTHING, at(150, new Started("Winter", 80, 140L)));
        assertEquals(new Action(winter, false), at(150, new Started("Winter", 80, 90L)));
    }

    @Test
    void aSeasonMissedWhileTheServerWasOffIsNotStarted() {
        assertEquals(Action.NOTHING, at(250));
        // and one that is still on starts late
        assertEquals(new Action(spring, false), at(400));
    }

    @Test
    void aSeasonStartedByHandIsLeftAloneUntilALaterOneIsDue() {
        assertEquals(Action.NOTHING, at(150, new Started("Event", 120, null)));
        assertEquals(new Action(spring, false), at(300, new Started("Event", 120, null)));
    }

    @Test
    void aClockThatIsSlightlyBehindDoesNotStartItTwice() {
        assertEquals(Action.NOTHING, at(101, new Started("Winter", 99, null)));
    }

    @Test
    void lastYearsSeasonOfTheSameNameDoesNotCount() {
        assertEquals(new Action(winter, false), at(100, new Started("Winter", 10, 50L)));
        // nor does last year's end date end this year's season
        List<Entry> both = List.of(new Entry("Winter", 10, 50L), new Entry("Winter", 100, 200L));
        assertEquals(Action.NOTHING, SeasonCalendar.decide(both, List.of(new Started("Winter", 100, null)), 150));
    }
}
