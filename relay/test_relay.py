"""Unit tests for relay input handling and reply formatting. Run: python -m unittest test_relay (inside relay/)."""
import time
import unittest
from unittest import mock

import relay


class FormatTests(unittest.TestCase):
    samosa = {
        "name": "Samosa", "portion_g": 150.0, "portion_source": "typical",
        "portion_nutrition": {"calories": 393, "protein": 9, "carbs": 46.5, "fat": 19.5, "fiber": 4.5},
    }
    rice = {
        "name": "White rice", "portion_g": 300.0, "portion_source": "user",
        "portion_nutrition": {"calories": 390, "protein": 8.1, "carbs": 84, "fat": 0.9, "fiber": 1.2},
    }

    def test_item_line_shows_portion_and_fibre(self):
        self.assertEqual(
            relay.format_item(self.samosa),
            "Samosa (typical portion, 150 g): 393 kcal, 9 g protein, 46.5 g carbs, 19.5 g fat, 4.5 g fibre.",
        )
        self.assertTrue(relay.format_item(self.rice).startswith("White rice (your portion, 300 g): 390 kcal"))

    def test_several_foods_show_total(self):
        reply = relay.build_reply({
            "status": "ok", "reply": "Tip.", "items": [self.samosa, self.rice],
            "total": {"calories": 783, "protein": 17.1, "carbs": 130.5, "fat": 20.4, "fiber": 5.7},
        })
        self.assertIn("Samosa (typical portion", reply)
        self.assertIn("White rice (your portion", reply)
        self.assertIn("Total for the meal: 783 kcal", reply)

    def test_single_food_has_no_total_line(self):
        reply = relay.build_reply({"status": "ok", "food": "Samosa", "confidence": 0.9, "items": [self.samosa], "reply": "Tip."})
        self.assertIn("Food: Samosa (90% sure)", reply)
        self.assertNotIn("Total", reply)

    def test_retry_shows_only_advice_and_disclaimer(self):
        reply = relay.build_reply({"status": "retry", "reason": "too_dark", "reply": "Too dark."})
        self.assertEqual(reply, "Too dark.\n\n" + relay.DISCLAIMER)

    def test_every_reply_ends_with_disclaimer(self):
        for data in (
            {"status": "ok", "food": "Samosa", "confidence": 0.8, "items": [], "reply": "Tip."},
            {"status": "retry", "reply": "Blurry."},
            {"status": "urgent", "reply": "Call emergency services."},
            {"status": "refused", "reply": "Ask a doctor."},
            {"status": "error", "reply": "That file is empty."},
            {"status": "ok", "reply": "General answer."},
        ):
            self.assertTrue(relay.build_reply(data).endswith(relay.DISCLAIMER), data)

    def test_choice_uses_phone_wording_when_given(self):
        self.assertEqual(relay.build_reply({"status": "choose", "reply": "Phone text", "candidates": []}), "Phone text")

    def test_choice_lists_top_three(self):
        reply = relay.build_reply({"status": "choose", "candidates": [
            {"label": "Samosa", "confidence": 0.41},
            {"label": "Spring_roll", "confidence": 0.22},
            {"label": "Pakora", "confidence": 0.10},
            {"label": "Extra", "confidence": 0.01},
        ]})
        self.assertIn("1. Samosa (41%)", reply)
        self.assertIn("2. Spring roll (22%)", reply)
        self.assertIn("3. Pakora (10%)", reply)
        self.assertNotIn("Extra", reply)


class ChoiceTests(unittest.TestCase):
    entry = {"candidates": ["Samosa", "Spring_roll", "Pakora"], "question": "", "time": 0}

    def test_numbers_and_names_resolve(self):
        self.assertEqual(relay.resolve_choice("1", self.entry), "Samosa")
        self.assertEqual(relay.resolve_choice(" 2. ", self.entry), "Spring_roll")
        self.assertEqual(relay.resolve_choice("#3", self.entry), "Pakora")
        self.assertEqual(relay.resolve_choice("spring roll", self.entry), "Spring_roll")

    def test_other_text_is_not_a_pick(self):
        self.assertIsNone(relay.resolve_choice("4", self.entry))
        self.assertIsNone(relay.resolve_choice("it was chicken curry", self.entry))
        self.assertIsNone(relay.resolve_choice("12", self.entry))

    def test_choice_expires(self):
        relay.remember_choice("u1", [{"label": "Samosa"}], "")
        relay.pending_choices["u1"]["time"] = time.time() - relay.CHOICE_TTL_SECONDS - 1
        self.assertIsNone(relay.take_choice("u1"))

    def test_pick_calls_food_endpoint_with_caption(self):
        relay.remember_choice("u2", [{"label": "Samosa"}, {"label": "Pakora"}], "is this ok for lunch?")
        with mock.patch.object(relay, "call_phone", return_value={"status": "ok", "food": "Pakora", "reply": "Tip."}) as call:
            relay.handle_text("u2", "2")
        call.assert_called_once_with(
            "/food", json_body={"label": "Pakora", "question": "is this ok for lunch?", "user": relay.user_id("u2")}
        )

    def test_non_pick_goes_to_describe(self):
        relay.remember_choice("u3", [{"label": "Samosa"}], "")
        with mock.patch.object(relay, "call_phone", return_value={"status": "ok", "reply": "x"}) as call:
            relay.handle_text("u3", "it was dal and rice")
        call.assert_called_once_with("/describe", json_body={"text": "it was dal and rice", "user": relay.user_id("u3")})


class ProfileAndPortionTests(unittest.TestCase):
    def test_user_id_is_stable_one_way_and_per_sender(self):
        a1, a2, b = relay.user_id("919876543210"), relay.user_id("919876543210"), relay.user_id("447700900123")
        self.assertEqual(a1, a2)
        self.assertNotEqual(a1, b)
        self.assertTrue(a1.startswith("wa_"))
        self.assertNotIn("9876543210", a1)

    def test_image_sends_user_and_caption(self):
        with mock.patch.object(relay, "call_phone", return_value={"status": "ok", "reply": "x"}) as call:
            relay.handle_image("u7", b"jpg", "large")
        _, kwargs = call.call_args
        self.assertEqual(kwargs["data"], {"user": relay.user_id("u7"), "question": "large"})

    def test_item_uses_portion_label_from_phone(self):
        item = {"name": "Samosa", "portion_g": 150.0, "portion_source": "size", "portion_label": "large portion",
                "portion_nutrition": {"calories": 393, "protein": 9, "carbs": 46.5, "fat": 19.5, "fiber": 4.5}}
        self.assertTrue(relay.format_item(item).startswith("Samosa (large portion, 150 g)"))

    def test_greeting_explains_profile(self):
        self.assertIn("allergic to nuts", relay.GREETING)
        self.assertIn("half plate", relay.GREETING)


class InputTests(unittest.TestCase):
    def test_greeting_does_not_call_phone(self):
        with mock.patch.object(relay, "call_phone") as call:
            self.assertEqual(relay.handle_text("u4", "Hi!"), relay.GREETING)
        call.assert_not_called()

    def test_empty_image_is_rejected_without_calling_phone(self):
        with mock.patch.object(relay, "call_phone") as call:
            self.assertIn("empty", relay.handle_image("u5", b"", ""))
        call.assert_not_called()

    def test_phone_unreachable_gives_friendly_message(self):
        with mock.patch.object(relay.requests, "post", side_effect=relay.requests.exceptions.ConnectionError()):
            self.assertEqual(relay.handle_text("u6", "is rice ok?"), relay.UNREACHABLE)


if __name__ == "__main__":
    unittest.main()
