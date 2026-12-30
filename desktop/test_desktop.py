#!/usr/bin/env python3
"""Checks for the desktop side's merge rules and edit checks. Run: python3 test_desktop.py"""
import json
import tempfile
import unittest
from pathlib import Path

import pcrm_desktop as d

DAY = d.DAY_MS


def write(folder, device, ops):
    with open(Path(folder) / f"changes-{device}.jsonl", "a", encoding="utf-8") as fh:
        for op in ops:
            fh.write(json.dumps(op) + "\n")


class DesktopTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.folder = Path(self.tmp.name)
        self.now = d.now_ms()
        write(self.folder, "phone-a1b2", [
            {"ts": 100, "dev": "phone-a1b2", "id": "t:inner", "f": {"name": "Inner circle", "cadenceDays": 7, "color": 0, "sort": 0}},
            {"ts": 100, "dev": "phone-a1b2", "id": "p:hana", "f": {"name": "Hana Sato", "tier": "inner", "phones": "[[\"+15550100188\",\"Mobile\"]]", "note": "", "nextTime": "", "ig": None, "birthday": None}},
            {"ts": 100, "dev": "phone-a1b2", "id": "p:omar", "f": {"name": "Omar Haddad", "tier": "inner", "phones": "[]", "note": "", "nextTime": "", "ig": None, "birthday": None}},
            {"ts": 100, "dev": "phone-a1b2", "id": "i:call1", "f": {"person": "hana", "account": None, "channel": "CALL", "direction": "MISSED", "at": self.now - 3600_000, "source": "CALL_LOG", "extKey": "call:1"}},
            {"ts": 100, "dev": "phone-a1b2", "id": "a:acc", "f": {"channel": "INSTAGRAM", "name": "omar.h", "person": None, "isGroup": False, "ignored": False, "lastAt": self.now, "count": 2}},
            {"ts": 100, "dev": "phone-a1b2", "id": "i:msg1", "f": {"person": None, "account": "acc", "channel": "INSTAGRAM", "direction": "IN", "at": self.now - 60_000, "source": "NOTIFICATION", "extKey": "n:1"}},
        ])
        self.state = d.State(self.folder)

    def tearDown(self):
        self.tmp.cleanup()

    def kinds(self, person):
        return sorted(x["kind"] for x in self.state.view()["pending"] if x["person"] == person)

    def test_reads_the_phone_file(self):
        v = self.state.view()
        self.assertEqual(["Hana Sato", "Omar Haddad"], [p["name"] for p in v["people"]])
        self.assertEqual("t:inner", v["people"][0]["tier"])
        self.assertEqual(["CALL_BACK", "REACH_OUT"], self.kinds("p:hana"))
        self.assertEqual(["REACH_OUT"], self.kinds("p:omar"))

    def test_logging_contact_rotates_and_clears_pending_and_undo_restores(self):
        op = {"id": "i:new", "f": {"person": "hana", "account": None, "channel": "WHATSAPP", "direction": "OUT", "at": self.now, "source": "MANUAL", "extKey": None}}
        self.state.write(d.check(self.state, [op]))
        hana = next(p for p in self.state.view()["people"] if p["id"] == "p:hana")
        self.assertEqual(self.now, hana["lastContactAt"])
        self.assertEqual([], self.kinds("p:hana"))
        self.state.write(d.check(self.state, [{"id": "i:new", "del": True}]))
        self.assertEqual(["CALL_BACK", "REACH_OUT"], self.kinds("p:hana"))
        # A second program reading the same folder sees the same thing.
        self.assertEqual(self.state.view()["pending"], d.State(self.folder).view()["pending"])

    def test_newest_edit_wins_and_a_slow_clock_still_wins_locally(self):
        write(self.folder, "phone-a1b2", [{"ts": self.now + 10 * DAY, "dev": "phone-a1b2", "id": "p:hana", "f": {"note": "from the phone, clock far ahead"}}])
        self.state.write(d.check(self.state, [{"id": "p:hana", "f": {"note": "from the desktop"}}]))
        self.assertEqual("from the desktop", self.state.view()["people"][0]["note"])
        write(self.folder, "phone-a1b2", [{"ts": 200, "dev": "phone-a1b2", "id": "p:hana", "f": {"note": "an old phone edit"}}])
        self.assertEqual("from the desktop", self.state.view()["people"][0]["note"])

    def test_dismiss_and_snooze(self):
        self.state.write(d.check(self.state, [{"id": "m:hana:CALL_BACK", "f": {"dismissedAt": d.now_ms()}}]))
        self.assertEqual(["REACH_OUT"], self.kinds("p:hana"))
        self.state.write(d.check(self.state, [{"id": "m:hana:REACH_OUT", "f": {"snoozeUntil": d.now_ms() + DAY}}]))
        self.assertEqual([], self.kinds("p:hana"))

    def test_deleting_a_tier_frees_its_people(self):
        self.state.write(d.check(self.state, [{"id": "t:inner", "del": True}]))
        v = self.state.view()
        self.assertEqual([], v["tiers"])
        self.assertEqual([None, None], [p["tier"] for p in v["people"]])

    def test_linking_an_account_moves_its_messages(self):
        self.state.write(d.check(self.state, [{"id": "a:acc", "f": {"person": "omar", "isGroup": False, "ignored": False}}]))
        self.assertEqual(["REACH_OUT", "TEXT_BACK"], self.kinds("p:omar"))

    def test_linking_an_instagram_account_adds_the_username(self):
        write(self.folder, "phone-a1b2", [
            {"ts": 300, "dev": "phone-a1b2", "id": "a:ig1", "f": {"channel": "INSTAGRAM", "name": "Omar K (@omar.k)", "lastAt": 1, "count": 1}},
            {"ts": 300, "dev": "phone-a1b2", "id": "a:ig2", "f": {"channel": "INSTAGRAM", "name": "Omar Khan", "lastAt": 1, "count": 1}},
        ])
        self.state.write(d.check(self.state, [{"id": "a:ig1", "f": {"person": "omar", "isGroup": False, "ignored": False}}]))
        self.assertEqual("omar.k", next(p for p in self.state.view()["people"] if p["id"] == "p:omar")["ig"])
        # Linking again, or an account whose name is not a username, adds nothing.
        self.assertFalse([c for c in d.check(self.state, [{"id": "a:ig1", "f": {"person": "omar"}}]) if c["id"] == "p:omar"])
        self.assertFalse([c for c in d.check(self.state, [{"id": "a:ig2", "f": {"person": "omar"}}]) if c["id"] == "p:omar"])
        self.assertEqual(["hana.k"], [d.ig_handle_of(n) for n in ("@hana.k",)])
        self.assertEqual(["a", "b"], d.ig_handles("@a, b a"))

    def test_edits_the_desktop_must_not_make_are_refused(self):
        for bad in (
            [{"id": "p:hana", "f": {"name": "Renamed"}}],                 # names belong to the phone
            [{"id": "p:nobody", "f": {"note": "x"}}],                      # people come from the phone
            [{"id": "i:call1", "del": True}],                              # phone records cannot be removed
            [{"id": "p:hana", "del": True}],
            [{"id": "i:x", "f": {"person": "hana", "channel": "CALL", "direction": "IN", "at": 1, "source": "CALL_LOG"}}],  # only entries made by hand
            [{"id": "x:1", "f": {}}],
            "nonsense",
        ):
            with self.assertRaises(ValueError):
                d.check(self.state, bad)

    def test_own_cadence_pause_skip_and_a_fresh_tier(self):
        def edit(person, **f):
            self.state.write(d.check(self.state, [{"id": person, "f": f}]))
        # Someone never contacted is not late until one cadence after joining the tier.
        edit("p:omar", tieredAt=self.now - DAY)
        self.assertEqual([], self.kinds("p:omar"))
        edit("p:omar", tieredAt=self.now - 8 * DAY)
        self.assertEqual(["REACH_OUT"], self.kinds("p:omar"))
        # Their own cadence wins over the tier's; 0 turns reminders off.
        edit("p:omar", cadence=30)
        self.assertEqual([], self.kinds("p:omar"))
        edit("p:omar", cadence=None, pausedUntil=self.now + DAY)
        self.assertEqual([], self.kinds("p:omar"))
        edit("p:omar", pausedUntil=0, skip=True)
        self.assertEqual([], self.kinds("p:omar"))
        edit("p:omar", skip=False)
        self.assertEqual(["REACH_OUT"], self.kinds("p:omar"))

    def test_i_need_to_reply_is_listed_until_contact(self):
        op = {"id": "i:todo", "f": {"person": "omar", "account": None, "channel": "INSTAGRAM", "direction": "IN", "at": self.now, "source": "MANUAL", "extKey": None}}
        self.state.write(d.check(self.state, [op]))
        self.assertEqual(["REACH_OUT", "TEXT_BACK"], self.kinds("p:omar"))
        out = {"id": "i:ans", "f": {"person": "omar", "account": None, "channel": "INSTAGRAM", "direction": "OUT", "at": self.now + 1, "source": "MANUAL", "extKey": None}}
        self.state.write(d.check(self.state, [out]))
        self.assertEqual([], self.kinds("p:omar"))

    def test_only_people_in_a_tier_except_what_you_added(self):
        # Hana leaves her tier; she has a missed call, and a message from an account linked to her.
        self.state.write(d.check(self.state, [{"id": "p:hana", "f": {"tier": None, "tieredAt": 0}}]))
        self.state.write(d.check(self.state, [{"id": "a:acc", "f": {"person": "hana", "isGroup": False, "ignored": False}}]))
        self.assertEqual(["CALL_BACK", "TEXT_BACK"], self.kinds("p:hana"))
        self.state.write(d.check(self.state, [{"id": "s:settings", "f": {"tieredOnly": True}}]))
        self.assertTrue(self.state.view()["settings"]["tieredOnly"])
        self.assertEqual([], self.kinds("p:hana"))
        self.assertEqual(["REACH_OUT"], self.kinds("p:omar"))  # still in a tier: unchanged
        # An "I need to reply" you add yourself still shows.
        todo = {"id": "i:todo", "f": {"person": "hana", "account": None, "channel": "SMS", "direction": "IN", "at": self.now, "source": "MANUAL", "extKey": None}}
        self.state.write(d.check(self.state, [todo]))
        self.assertEqual(["TEXT_BACK"], self.kinds("p:hana"))
        # Only that one setting, only booleans.
        for bad in ({"id": "s:settings", "f": {"lock": "no"}}, {"id": "s:other", "f": {"tieredOnly": True}}, {"id": "s:settings", "f": {"tieredOnly": "yes"}}):
            with self.assertRaises(ValueError):
                d.check(self.state, [bad])

    def test_an_answered_call_counts_as_contact(self):
        # Omar wrote on Instagram, then rang and you picked up: he moves to the back and nothing is pending.
        self.state.write(d.check(self.state, [{"id": "a:acc", "f": {"person": "omar", "isGroup": False, "ignored": False}}]))
        write(self.folder, "phone-a1b2", [{"ts": 200, "dev": "phone-a1b2", "id": "i:in", "f": {"person": "omar", "account": None, "channel": "CALL", "direction": "IN", "at": self.now - 1000, "source": "CALL_LOG", "extKey": "call:7"}}])
        omar = next(p for p in self.state.view()["people"] if p["id"] == "p:omar")
        self.assertEqual(self.now - 1000, omar["lastContactAt"])
        self.assertEqual([], self.kinds("p:omar"))
        # A typed "I need to reply" about a call is not contact.
        self.state.write(d.check(self.state, [{"id": "i:todo", "f": {"person": "hana", "account": None, "channel": "CALL", "direction": "IN", "at": self.now, "source": "MANUAL", "extKey": None}}]))
        hana = next(p for p in self.state.view()["people"] if p["id"] == "p:hana")
        self.assertIsNone(hana["lastContactAt"])
        self.assertIn("TEXT_BACK", self.kinds("p:hana"))

    def test_names_and_handles_suggest_a_person(self):
        people = [{"id": "p:k", "name": "Hana Kim", "tier": "t:1", "lastContactAt": 5}, {"id": "p:s", "name": "Hana Sato", "tier": None},
                  {"id": "p:z", "name": "Zoë Brandt", "tier": "t:1"}]
        self.assertEqual(["p:s"], d.name_matches("hana_sato", people)[:1])
        self.assertEqual(["p:s"], d.name_matches("Hana Sato 🌸", people)[:1])
        self.assertEqual(["p:k"], d.name_matches("hana.k", people)[:1])
        self.assertEqual(["p:z"], d.name_matches("zoe.b", people))
        self.assertEqual(["p:k", "p:s"], d.name_matches("hana", people))
        self.assertEqual([], d.name_matches("random_guy", people))
        more = people + [{"id": "p:m", "name": "Ann McDonald", "tier": None}, {"id": "p:i", "name": "Sam Ito", "tier": None}]
        self.assertEqual(["p:m"], d.name_matches("mcdonald.ann", more)[:1])
        self.assertEqual(["p:m"], d.name_matches("AnnMcDonald", more)[:1])
        self.assertEqual([], d.name_matches("Samsung Members", more))
        self.assertEqual(["p:z"], d.name_matches("ZoëBrandt", people))
        self.assertEqual(d.name_words("ZoëBrandt"), ["zoe", "brandt"])
        # The page gets the suggestion with the account.
        acc = next(a for a in self.state.view()["accounts"] if a["id"] == "a:acc")
        self.assertEqual(["p:omar"], acc["suggest"])

    def test_plans_hold_back_reach_out_then_ask_and_log(self):
        hour = 3600_000
        # Hana was last contacted long ago, so she is due; a plan with her takes her off Reach out.
        write(self.folder, "phone-a1b2", [{"ts": 200, "dev": "phone-a1b2", "id": "i:old", "f": {"person": "hana", "account": None, "channel": "SMS", "direction": "OUT", "at": self.now - 20 * DAY, "source": "SMS_LOG", "extKey": "sms:9"}}])
        self.assertIn("REACH_OUT", self.kinds("p:hana"))
        plan = {"person": "hana", "kind": "CALL", "at": self.now + hour, "end": self.now + 2 * hour, "title": "Call Hana", "state": "OPEN", "ours": True}
        self.state.write(d.check(self.state, [{"id": "e:plan1", "f": plan}]))
        view = self.state.view()
        self.assertEqual(["Call Hana"], [x["title"] for x in view["plans"]])
        self.assertNotIn("REACH_OUT", self.kinds("p:hana"))
        self.assertNotIn("PLAN", self.kinds("p:hana"))
        # A plan that has ended is a question; answering it closes it.
        self.state.write(d.check(self.state, [{"id": "e:plan2", "f": dict(plan, at=self.now - 2 * hour, end=self.now - hour)}]))
        self.assertIn("PLAN", self.kinds("p:hana"))
        self.state.write(d.check(self.state, [{"id": "e:plan2", "f": {"state": "DONE"}}, {"id": "e:plan1", "f": {"state": "NO"}}]))
        self.assertEqual([], self.state.view()["plans"])
        self.assertIn("REACH_OUT", self.kinds("p:hana"))
        for bad in (
            [{"id": "e:x", "f": dict(plan, person="nobody")}],
            [{"id": "e:x", "f": dict(plan, kind="PARTY")}],
            [{"id": "e:x", "f": dict(plan, end=plan["at"] - 1)}],
            [{"id": "e:x", "f": {"person": "hana"}}],
            [{"id": "e:plan1", "f": {"title": "Something else"}}],
            [{"id": "e:plan1", "del": True}],
        ):
            with self.assertRaises(ValueError):
                d.check(self.state, bad)

    def test_reminders_you_set(self):
        hour = 3600_000
        r = {"person": "hana", "kind": "MESSAGE", "at": self.now + hour, "note": "Ask about the new job", "done": False}
        self.state.write(d.check(self.state, [{"id": "r:n1", "f": r}]))
        self.assertEqual([{"id": "r:n1", "person": "p:hana", "kind": "MESSAGE", "at": self.now + hour, "note": "Ask about the new job"}],
                         self.state.view()["nudges"])
        # Once the phone has sent it, it is no longer listed; removing one is allowed here.
        write(self.folder, "phone-a1b2", [{"ts": d.now_ms() + 10_000, "dev": "phone-a1b2", "id": "r:n1", "f": {"done": True}}])
        self.state.reload()
        self.assertEqual([], self.state.view()["nudges"])
        self.state.write(d.check(self.state, [{"id": "r:n2", "f": dict(r, kind="CALL")}]))
        self.state.write(d.check(self.state, [{"id": "r:n2", "f": {"at": self.now + 2 * hour, "note": ""}}]))
        self.assertEqual([(self.now + 2 * hour, "")], [(x["at"], x["note"]) for x in self.state.view()["nudges"]])
        self.state.write(d.check(self.state, [{"id": "r:n2", "del": True}]))
        self.assertEqual([], self.state.view()["nudges"])
        # Reminders go into backups.
        self.assertIn(b"r:n1", self.state.backup())
        for bad in (
            [{"id": "r:x", "f": dict(r, person="nobody")}],
            [{"id": "r:x", "f": dict(r, kind="EMAIL")}],
            [{"id": "r:x", "f": dict(r, at="soon")}],
            [{"id": "r:x", "f": dict(r, done=True)}],
            [{"id": "r:x", "f": {"person": "hana"}}],
            [{"id": "r:n1", "f": {"person": "omar"}}],
            [{"id": "r:x", "f": dict(r, note="x" * 2001)}],
        ):
            with self.assertRaises(ValueError):
                d.check(self.state, bad)

    def test_contact_photos_from_the_phone(self):
        import base64
        jpeg = base64.b64encode(b"\xff\xd8\xff\xe0" + b"x" * 200).decode()
        write(self.folder, "phone-a1b2", [
            {"ts": 300, "dev": "phone-a1b2", "id": "p:hana", "f": {"photo": jpeg}},
            {"ts": 300, "dev": "phone-a1b2", "id": "p:omar", "f": {"photo": base64.b64encode(b"<svg>" + b"x" * 200).decode()}},
        ])
        self.state.reload()
        people = {p["id"]: p for p in self.state.view()["people"]}
        self.assertRegex(people["p:hana"]["photo"], r"^[0-9a-f]{12}$")
        self.assertIsNone(people["p:omar"]["photo"])  # not a JPEG: never served
        self.assertEqual(self.state.photo("p:hana")[:3], b"\xff\xd8\xff")
        self.assertIsNone(self.state.photo("p:omar"))
        # The desktop cannot set a photo itself.
        with self.assertRaises(ValueError):
            d.check(self.state, [{"id": "p:hana", "f": {"photo": jpeg}}])

    def test_calendar_birthdays_are_not_plans(self):
        write(self.folder, "phone-a1b2", [
            {"ts": 200, "dev": "phone-a1b2", "id": "e:bd", "f": {"person": "hana", "kind": "HANGOUT", "at": self.now - 2 * DAY, "end": self.now - DAY, "title": "Hana Sato's birthday", "state": "OPEN", "ours": False}},
            {"ts": 200, "dev": "phone-a1b2", "id": "e:din", "f": {"person": "hana", "kind": "HANGOUT", "at": self.now - 2 * DAY, "end": self.now - DAY, "title": "Dinner with Hana", "state": "OPEN", "ours": False}},
        ])
        self.state.reload()
        self.assertEqual([x["id"] for x in self.state.view()["plans"]], ["e:din"])

    def test_usual_rhythm_and_following_it(self):
        days = lambda *n: [self.now - x * DAY for x in n]
        self.assertIsNone(d.rhythm_days(days(1, 8, 15), self.now))
        self.assertEqual(7, d.rhythm_days(days(1, 1, 8, 15, 22, 60, 500), self.now))
        write(self.folder, "phone-a1b2", [
            {"ts": 300 + n, "dev": "phone-a1b2", "id": f"i:r{n}", "f": {"person": "omar", "account": None, "channel": "CALL", "direction": "OUT", "at": self.now - n * DAY, "source": "CALL_LOG", "extKey": f"call:r{n}"}}
            for n in (9, 14, 19, 24)])
        omar = next(p for p in self.state.view()["people"] if p["id"] == "p:omar")
        self.assertEqual(5, omar["rhythm"])
        self.assertIn("REACH_OUT", self.kinds("p:omar"))          # weekly tier, 9 days ago
        self.state.write(d.check(self.state, [{"id": "p:omar", "f": {"cadence": -1}}]))
        self.assertIn("REACH_OUT", self.kinds("p:omar"))          # usual gap 5 days, so due after 8
        self.assertEqual(8, d.cadence_of({"cadence": -1, "rhythm": 5}, {"cadenceDays": 7}))
        self.assertEqual(7, d.cadence_of({"cadence": -1, "rhythm": None}, {"cadenceDays": 7}))

    def test_sorting_into_tiers_knows_how_often_you_are_in_touch(self):
        days = lambda *n: [self.now - x * DAY for x in n]
        self.assertIsNone(d.touch_gap(days(1, 8), self.now))
        self.assertEqual(7, d.touch_gap(days(1, 1, 8, 15), self.now))
        self.assertEqual(30, d.touch_gap(days(30, 32, 34), self.now))  # quiet since: the time since counts
        write(self.folder, "phone-a1b2", [
            {"ts": 300, "dev": "phone-a1b2", "id": "p:lin", "f": {"name": "Lin Wu", "tier": None, "phones": "[]"}}] + [
            {"ts": 300 + n, "dev": "phone-a1b2", "id": f"i:l{n}", "f": {"person": "lin", "account": None, "channel": "SMS", "direction": "IN", "at": self.now - n * DAY, "source": "SMS_LOG", "extKey": f"sms:l{n}"}}
            for n in (2, 5, 8)])
        people = {p["id"]: p for p in self.state.view()["people"]}
        self.assertEqual(3, people["p:lin"]["gap"])
        self.assertEqual(self.now - 2 * DAY, people["p:lin"]["activity"])
        self.assertIsNone(people["p:hana"]["gap"])               # in a tier already
        self.assertEqual(self.now - 3600_000, people["p:hana"]["activity"])  # a missed call is still activity

    def test_half_written_and_foreign_lines_are_skipped(self):
        with open(self.folder / "changes-phone-a1b2.jsonl", "a") as fh:
            fh.write('{"ts": 300, "dev": "phone-a1b2", "id": "p:hana", "f": {"note": "cut o')
        self.assertEqual("", self.state.view()["people"][0]["note"])

    def test_a_failed_write_is_not_kept_in_memory(self):
        from unittest import mock
        self.state.view()
        real_open = open

        def refuse(path, mode="r", *a, **kw):
            if "a" in mode and str(path).endswith("changes-desktop.jsonl"):
                raise OSError("disk full")
            return real_open(path, mode, *a, **kw)
        with mock.patch("builtins.open", refuse):
            with self.assertRaises(OSError):
                self.state.write([{"id": "p:hana", "f": {"note": "lost"}}])
        self.assertEqual("", self.state.view()["people"][0]["note"])

    def test_birthdays_ages_and_other_dates(self):
        today = d.dt.date.today()
        soon = today + d.dt.timedelta(days=2)
        later = today + d.dt.timedelta(days=10)
        tomorrow = today + d.dt.timedelta(days=1)
        write(self.folder, "phone-a1b2", [
            {"ts": 400, "dev": "phone-a1b2", "id": "p:hana", "f": {
                "birthday": f"{soon.year - 30}-{soon:%m-%d}", "dates": f"{tomorrow.year - 10}-{tomorrow:%m-%d} Anniversary\n{later:%m-%d} Graduation\n{soon:%m-%d} First met"}},
            {"ts": 400, "dev": "phone-a1b2", "id": "p:omar", "f": {"birthday": later.strftime("%m-%d")}},
        ])
        def lines():
            return [x["line"] for x in self.state.view()["pending"] if x["person"] == "p:hana" and "line" in x]
        # Two other dates in the same few days each get their own reminder.
        self.assertEqual(["Turns 30 in 2 days", "Anniversary tomorrow · 10 years", "First met in 2 days"], lines())
        self.assertNotIn("BIRTHDAY", self.kinds("p:omar"))
        hana = self.state.view()["people"][0]
        self.assertEqual(["Birthday", "Anniversary", "Graduation", "First met"], [u["label"] for u in hana["dates"]])
        self.assertIsNone(hana["dates"][2]["years"])
        # Dismissing one date leaves the birthday and the other date.
        self.state.write(d.check(self.state, [{"id": f"m:hana:DATE:{tomorrow:%m-%d}", "f": {"dismissedAt": d.now_ms()}}]))
        self.assertEqual(["Turns 30 in 2 days", "First met in 2 days"], lines())
        self.assertEqual(d.dt.date(2027, 2, 28), d.next_birthday("02-29", d.dt.date(2027, 1, 1)))
        self.assertEqual(d.dt.date(2027, 2, 28), d.next_birthday("2000-02-29", d.dt.date(2027, 1, 1)))


class GitHubTest(unittest.TestCase):
    """Two computers-worth of state sharing one git remote (a local bare repository stands in for GitHub)."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.key = d.master_key("correct horse battery", "Someone/Sync")
        d.subprocess.run(["git", "init", "--quiet", "--bare", "-b", "main", str(self.root / "remote.git")], check=True)

    def tearDown(self):
        self.tmp.cleanup()

    def side(self, name, key=None):
        g = d.GitHub("someone/sync", key or self.key, self.root / name / "clone", remote=str(self.root / "remote.git"))
        g.prepare()
        (self.root / name / "folder").mkdir(parents=True, exist_ok=True)
        return d.State(self.root / name / "folder", g)

    def test_seal_roundtrip_and_tamper(self):
        text = ('{"ts":1,"dev":"phone-a1b2","id":"p:x","f":{"note":"héllo"}}\n' * 50).encode()
        blob = d.seal(self.key, text)
        self.assertEqual(text, d.unseal(self.key, blob))
        self.assertNotIn(b"phone", blob)
        self.assertLess(len(blob), len(text) // 4)
        self.assertEqual(self.key, d.master_key("correct horse battery", "someone/sync"))
        with self.assertRaises(d.WrongPassphrase):
            d.unseal(d.master_key("wrong", "someone/sync"), blob)
        with self.assertRaises(d.WrongPassphrase):
            d.unseal(self.key, blob[:20] + bytes([blob[20] ^ 1]) + blob[21:])

    def test_changes_travel_through_the_repository_encrypted(self):
        a = self.side("a")
        # Stand in for the phone: an encrypted file from another device, pushed by a second clone.
        phone = d.GitHub("someone/sync", self.key, self.root / "phone" / "clone", remote=str(self.root / "remote.git"))
        phone.prepare()
        old = d.DEVICE
        try:
            d.DEVICE = "phone-a1b2"
            phone.publish([json.dumps(op) for op in (
                {"ts": 100, "dev": "phone-a1b2", "id": "t:inner", "f": {"name": "Inner circle", "cadenceDays": 7, "color": 0, "sort": 0}},
                {"ts": 100, "dev": "phone-a1b2", "id": "p:hana", "f": {"name": "Hana Sato", "tier": "inner", "phones": "[]", "note": "secret note"}},
            )])
        finally:
            d.DEVICE = old
        phone.sync()
        self.assertIsNone(phone.error)
        a.github.sync()
        self.assertIsNone(a.github.error)
        self.assertEqual(["Hana Sato"], [p["name"] for p in a.view()["people"]])
        self.assertIn("phone-a1b2", a.view()["devices"])
        # An edit here is uploaded and reaches the other side; nothing readable is in the repository.
        a.write(d.check(a, [{"id": "p:hana", "f": {"note": "from the desktop"}}]))
        a.github.sync()
        self.assertIsNone(a.github.error)
        phone.sync()
        notes = [op["f"]["note"] for op in phone.changes() if op["id"] == "p:hana" and "note" in op.get("f", {})]
        self.assertEqual(["from the desktop", "secret note"], sorted(notes))
        raw = b"".join(f.read_bytes() for f in (self.root / "phone" / "clone").glob("changes/*/*.bin"))
        self.assertNotIn(b"Hana", raw)
        self.assertNotIn(b"secret", raw)
        # A restart reads the same state, and a wrong passphrase is refused.
        self.assertEqual("from the desktop", self.side("a").view()["people"][0]["note"])
        with self.assertRaises(d.WrongPassphrase):
            self.side("c", d.master_key("wrong", "someone/sync")).view()

    def test_changes_made_before_github_was_turned_on_are_uploaded_once(self):
        folder = self.root / "a" / "folder"
        folder.mkdir(parents=True)
        d.State(folder).write([{"id": "t:x", "f": {"name": "Old tier", "cadenceDays": 7, "color": 0, "sort": 0}}])
        a = self.side("a")
        a.backfill()
        a.backfill()
        self.assertEqual(1, len(a.github.names()))
        self.assertEqual(["Old tier"], [op["f"]["name"] for op in a.github.changes("desktop")])

    def test_tidy_replaces_many_files_with_one_and_loses_nothing(self):
        a, b = self.side("a"), self.side("b")
        a.github.TIDY_AT = 3
        a.write([{"id": "t:x", "f": {"name": "Tier", "cadenceDays": 7, "color": 0, "sort": 0}}])
        for n in range(5):
            a.write([{"id": "t:x", "f": {"name": f"Tier {n}"}}])
        a.github.sync()
        b.github.sync()
        # b has a change waiting when a tidies.
        b.write([{"id": "t:y", "f": {"name": "From b", "cadenceDays": 0, "color": 1, "sort": 1}}])
        a.github.sync()
        self.assertIsNone(a.github.error)
        self.assertEqual(1, len(a.github.names()))
        self.assertEqual("1", a.github.git("rev-list", "--count", "HEAD").stdout.strip())
        b.github.sync()
        self.assertIsNone(b.github.error)
        a.github.sync()
        for side in (a, b, self.side("c")):
            self.assertEqual(["From b", "Tier 4"], sorted(t["name"] for t in side.view()["tiers"]))
        # Starting again does not upload the folder's old lines a second time.
        before = len(a.github.names())
        a.backfill()
        self.assertEqual(before, len(a.github.names()))

    def test_a_long_change_file_is_rewritten_as_a_snapshot_under_an_epoch_line(self):
        a = self.side("a")
        a.COMPACT_MIN = 1
        a.write([{"id": "t:x", "f": {"name": "Tier", "cadenceDays": 7, "color": 0, "sort": 0}}])
        for n in range(30):
            a.write([{"id": "t:x", "f": {"name": f"Tier {n}"}}])
        path = a.folder / "changes-desktop.jsonl"
        lines = path.read_text().splitlines()
        self.assertLess(len(lines), 10)
        self.assertIn("epoch", json.loads(lines[0]))
        self.assertEqual(["Tier 29"], [t["name"] for t in a.view()["tiers"]])
        self.assertEqual(["Tier 29"], [t["name"] for t in d.State(a.folder).view()["tiers"]])
        self.assertEqual([], list(a.folder.glob("*.tmp")))


if __name__ == "__main__":
    unittest.main()
