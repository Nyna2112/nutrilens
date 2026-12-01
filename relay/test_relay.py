"""Unit tests for relay input handling and reply formatting. Run: python -m unittest test_relay (inside relay/)."""
import time
import unittest
from unittest import mock

import relay


class FormatTests(unittest.TestCase):
    def test_nutrition_scaled_to_portion_and_includes_fibre(self):
        n = {"name": "Samosa", "calories": 262, "protein": 6, "carbs": 31, "fat": 13, "fiber": 3.0, "portion_g": 150}
        self.assertEqual(
            relay.format_nutrition(n),
            "Typical portion (150 g): 393 kcal, 9 g protein, 46.5 g carbs, 19.5 g fat, 4.5 g fibre.",
        )

    def test_zero_portion_falls_back_to_100g(self):
        n = {"calories": 100, "protein": 1, "carbs": 1, "fat": 1, "portion_g": 0}
        self.assertTrue(relay.format_nutrition(n).startswith("Typical portion (100 g): 100 kcal"))

    def test_every_reply_ends_with_disclaimer(self):
        for data in (
            {"status": "ok", "food": "Samosa", "confidence": 0.8, "nutrition": None, "reply": "Tip."},
            {"status": "urgent", "reply": "Call emergency services."},
            {"status": "refused", "reply": "Ask a doctor."},
            {"status": "error", "reply": "That file is empty."},
            {"status": "ok", "reply": "General answer."},
        ):
            self.assertTrue(relay.build_reply(data).endswith(relay.DISCLAIMER), data)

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
        call.assert_called_once_with("/food", json_body={"label": "Pakora", "question": "is this ok for lunch?"})

    def test_non_pick_goes_to_describe(self):
        relay.remember_choice("u3", [{"label": "Samosa"}], "")
        with mock.patch.object(relay, "call_phone", return_value={"status": "ok", "reply": "x"}) as call:
            relay.handle_text("u3", "it was dal and rice")
        call.assert_called_once_with("/describe", json_body={"text": "it was dal and rice"})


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
