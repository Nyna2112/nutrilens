import hashlib
import hmac
import os
import re
import secrets
import sys
import time
import threading
import logging
import requests
from fastapi import FastAPI, Request, BackgroundTasks, HTTPException
from fastapi.responses import PlainTextResponse

app = FastAPI()

logger = logging.getLogger("relay")
if not logger.handlers:
    handler = logging.StreamHandler()
    handler.setFormatter(logging.Formatter("%(asctime)s [%(levelname)s] %(name)s: %(message)s"))
    logger.addHandler(handler)
logger.setLevel(logging.INFO)

VERIFY_TOKEN = os.getenv("VERIFY_TOKEN", "")
WHATSAPP_TOKEN = os.getenv("WHATSAPP_TOKEN", "")
PHONE_NUMBER_ID = os.getenv("PHONE_NUMBER_ID", "")
ASSESS_URL = os.getenv("ASSESS_URL", "http://localhost:8080/assess")
PHONE_BASE_URL = ASSESS_URL.rsplit("/", 1)[0]

DISCLAIMER = "This is general advice, not medical advice."
UNREACHABLE = "I can't reach the analysis phone right now. Please try again later."
GREETING = (
    "Hi! Send me a photo of your meal (you can add a caption like \"large\", \"half plate\" or \"300 g\"), "
    "or type a question about food and nutrition.\n\n"
    "To personalise my advice, tell me things like \"my goal is weight loss\", \"I'm vegetarian\" "
    "or \"I'm allergic to nuts\". Send \"my profile\" to see it or \"reset my profile\" to clear it."
)


def _load_salt() -> bytes:
    """Secret salt for user ids. Kept in relay/.user_salt (gitignored) so ids stay stable between runs."""
    env = os.getenv("USER_ID_SALT")
    if env:
        return env.encode()
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".user_salt")
    try:
        with open(path, "rb") as f:
            salt = f.read().strip()
            if salt:
                return salt
    except FileNotFoundError:
        pass
    salt = secrets.token_hex(32).encode()
    with open(path, "wb") as f:
        f.write(salt)
    return salt


USER_SALT = _load_salt()


def user_id(sender: str) -> str:
    """One-way id for a WhatsApp number. The phone keys profiles by this, never by the number itself."""
    return "wa_" + hmac.new(USER_SALT, sender.encode(), hashlib.sha256).hexdigest()[:32]
CHOICE_TTL_SECONDS = 10 * 60

processed_message_ids = set()
processed_lock = threading.Lock()
request_lock = threading.Lock()

# sender -> {"candidates": [labels], "question": str, "time": float}
pending_choices = {}
pending_lock = threading.Lock()


# ---------- Calls to the phone ----------

def call_phone(path: str, files: dict = None, data: dict = None, json_body: dict = None) -> dict:
    """POST to the on-device server. Returns its JSON, or raises RuntimeError with a user-facing message."""
    url = f"{PHONE_BASE_URL}{path}"
    try:
        with request_lock:
            if json_body is not None:
                resp = requests.post(url, json=json_body, timeout=120)
            else:
                resp = requests.post(url, files=files, data=data, timeout=120)
    except requests.exceptions.RequestException as e:
        logger.error(f"Cannot reach phone at {url}: {e}")
        raise RuntimeError(UNREACHABLE)

    if resp.status_code == 429:
        raise RuntimeError("The assistant is busy with another request. Please try again in a minute.")
    if resp.status_code == 503:
        raise RuntimeError("The AI model is not loaded on the phone yet. Please open the app and load a model.")
    try:
        payload = resp.json()
    except ValueError:
        payload = {}
    # 400 errors from the phone carry a friendly "reply" (empty file, not an image, ...)
    if resp.status_code == 200 or (resp.status_code == 400 and payload.get("reply")):
        return payload
    logger.error(f"Phone {path} returned status {resp.status_code}: {resp.text[:200]}")
    raise RuntimeError(f"Something went wrong on the phone (error {resp.status_code}). Please try again.")


# ---------- Reply formatting ----------

def _fmt(value: float) -> str:
    return f"{value:.1f}".rstrip("0").rstrip(".")


def format_amounts(t: dict) -> str:
    """t holds values already scaled to the portion (calories, protein, carbs, fat, fiber)."""
    return (
        f"{int(round(t.get('calories', 0)))} kcal, {_fmt(t.get('protein', 0))} g protein, "
        f"{_fmt(t.get('carbs', 0))} g carbs, {_fmt(t.get('fat', 0))} g fat, {_fmt(t.get('fiber', 0))} g fibre"
    )


def format_item(item: dict) -> str:
    grams = _fmt(item.get("portion_g", 0))
    which = item.get("portion_label") or ("your portion" if item.get("portion_source") == "user" else "typical portion")
    return f"{item.get('name', '')} ({which}, {grams} g): {format_amounts(item.get('portion_nutrition', {}))}."


def format_choice(candidates: list) -> str:
    lines = [
        f"{i + 1}. {c.get('label', '?').replace('_', ' ')} ({int(c.get('confidence', 0) * 100)}%)"
        for i, c in enumerate(candidates[:3])
    ]
    return (
        "I'm not fully sure what this food is. My top guesses are:\n"
        + "\n".join(lines)
        + "\n\nReply with the number of the right one, or type what the meal is."
    )


def build_reply(data: dict) -> str:
    status = data.get("status", "ok")
    if status == "choose":
        # The phone sends the wording (it differs when the photo may not show food at all).
        return data.get("reply") or format_choice(data.get("candidates", []))

    parts = []
    if status == "ok":
        food = data.get("food")
        items = data.get("items") or []
        if food:
            conf = data.get("confidence")
            label = food.replace("_", " ")
            parts.append(f"Food: {label} ({int(conf * 100)}% sure)" if conf is not None and conf < 1 else f"Food: {label}")
        if items:
            parts.append("\n".join(format_item(i) for i in items))
            if len(items) > 1 and isinstance(data.get("total"), dict):
                parts.append(f"Total for the meal: {format_amounts(data['total'])}.")
        elif food:
            parts.append("Nutrition data is not available for this food.")

    if data.get("reply"):
        parts.append(data["reply"])
    parts.append(DISCLAIMER)
    return "\n\n".join(p for p in parts if p)


# ---------- Pending top-3 choices ----------

def remember_choice(sender: str, candidates: list, question: str):
    with pending_lock:
        pending_choices[sender] = {
            "candidates": [c.get("label", "") for c in candidates[:3]],
            "question": question or "",
            "time": time.time(),
        }


def take_choice(sender: str):
    with pending_lock:
        entry = pending_choices.pop(sender, None)
    if entry and time.time() - entry["time"] <= CHOICE_TTL_SECONDS:
        return entry
    return None


def resolve_choice(text: str, entry: dict):
    """Returns the picked label, or None if the text isn't a pick."""
    t = text.strip().lower().rstrip(".")
    m = re.fullmatch(r"(?:#|no\.?\s*|option\s*)?([1-3])", t)
    if m:
        idx = int(m.group(1)) - 1
        if idx < len(entry["candidates"]):
            return entry["candidates"][idx]
    for label in entry["candidates"]:
        if t == label.lower().replace("_", " "):
            return label
    return None


# ---------- Message handlers ----------

def handle_text(sender: str, text: str) -> str:
    if text.lower().strip(" !.") in {"hi", "hello", "hey", "help", "start", "menu"}:
        return GREETING
    try:
        uid = user_id(sender)
        entry = take_choice(sender)
        if entry:
            label = resolve_choice(text, entry)
            if label:
                return build_reply(call_phone("/food", json_body={"label": label, "question": entry["question"], "user": uid}))
            # Not a pick: treat the text as the user's description of the meal.
        return build_reply(call_phone("/describe", json_body={"text": text, "user": uid}))
    except RuntimeError as e:
        return str(e)


def handle_image(sender: str, img_bytes: bytes, caption: str) -> str:
    if not img_bytes:
        return "That photo was empty. Please send it again."
    try:
        files = {"image": ("image.jpg", img_bytes, "image/jpeg")}
        data = {"user": user_id(sender)}
        if caption:
            data["question"] = caption
        result = call_phone("/assess", files=files, data=data)
        if result.get("status") == "choose":
            remember_choice(sender, result.get("candidates", []), caption)
        return build_reply(result)
    except RuntimeError as e:
        return str(e)


# ---------- WhatsApp webhook ----------

@app.get("/webhook")
async def verify_webhook(request: Request):
    mode = request.query_params.get("hub.mode")
    token = request.query_params.get("hub.verify_token")
    challenge = request.query_params.get("hub.challenge")

    if mode == "subscribe" and token == VERIFY_TOKEN:
        return PlainTextResponse(challenge)
    raise HTTPException(status_code=403, detail="Verification failed")


@app.post("/webhook")
async def webhook_receiver(request: Request, background_tasks: BackgroundTasks):
    try:
        body = await request.json()
    except Exception:
        return {"status": "ok"}

    background_tasks.add_task(process_webhook_payload, body)
    return {"status": "ok"}


def process_webhook_payload(body: dict):
    try:
        for entry in body.get("entry", []):
            for change in entry.get("changes", []):
                value = change.get("value", {})
                for msg in value.get("messages", []):
                    msg_id = msg.get("id")
                    if not msg_id:
                        continue
                    with processed_lock:
                        if msg_id in processed_message_ids:
                            continue
                        processed_message_ids.add(msg_id)

                    sender = msg.get("from", "")
                    msg_type = msg.get("type", "unknown")
                    last4 = sender[-4:] if len(sender) >= 4 else sender
                    logger.info(f"Incoming message type: {msg_type}, sender ending in: {last4}")

                    if msg_type == "text":
                        text_body = msg.get("text", {}).get("body", "").strip()
                        if text_body:
                            send_whatsapp_message(sender, handle_text(sender, text_body))
                    elif msg_type == "image":
                        image_info = msg.get("image", {})
                        media_id = image_info.get("id")
                        if not media_id:
                            continue
                        img_bytes, error = download_whatsapp_media(media_id)
                        reply = error or handle_image(sender, img_bytes, image_info.get("caption", ""))
                        send_whatsapp_message(sender, reply)
                    else:
                        send_whatsapp_message(sender, "I can only read meal photos and text messages. " + GREETING)
    except Exception as e:
        logger.exception(f"Error processing webhook payload: {e}")


def download_whatsapp_media(media_id: str):
    """Returns (bytes, None) or (None, user-facing error). Image is kept in memory only."""
    headers = {"Authorization": f"Bearer {WHATSAPP_TOKEN}"}
    try:
        resp = requests.get(f"https://graph.facebook.com/v23.0/{media_id}", headers=headers, timeout=30)
        logger.info(f"WhatsApp GET media info - Status: {resp.status_code}")
        if resp.status_code != 200:
            return None, "Could not retrieve the image from WhatsApp. Please try again."
        download_url = resp.json().get("url")
        if not download_url:
            return None, "Could not download the image from WhatsApp."
        img_resp = requests.get(download_url, headers=headers, timeout=60)
        if img_resp.status_code != 200:
            logger.error(f"Failed to download image bytes, status: {img_resp.status_code}")
            return None, "Failed to download the image. Please send it again."
        return img_resp.content, None
    except Exception as e:
        logger.exception(f"Media download failed: {e}")
        return None, "Failed to download the image. Please send it again."


def send_whatsapp_message(to_number: str, message_body: str):
    if not WHATSAPP_TOKEN or not PHONE_NUMBER_ID:
        logger.warning("WhatsApp credentials not configured. Cannot send message.")
        return
    api_url = f"https://graph.facebook.com/v23.0/{PHONE_NUMBER_ID}/messages"
    headers = {
        "Authorization": f"Bearer {WHATSAPP_TOKEN}",
        "Content-Type": "application/json"
    }
    payload = {
        "messaging_product": "whatsapp",
        "to": to_number,
        "text": {"body": message_body}
    }
    try:
        resp = requests.post(api_url, json=payload, headers=headers, timeout=30)
        logger.info(f"WhatsApp send message - Status: {resp.status_code}")
        if resp.status_code != 200:
            logger.error(f"WhatsApp send failed: {resp.text[:300]}")
    except Exception as e:
        logger.exception(f"Failed to send WhatsApp message: {e}")


# ---------- Local test modes (no Meta calls) ----------

def _print_reply(reply: str):
    print("\n--- WhatsApp Reply ---")
    print(reply)
    print("----------------------")


def run_local_test(image_path: str, question: str, pick: str = ""):
    if not os.path.exists(image_path):
        print(f"Error: Image file not found at {image_path}")
        sys.exit(1)
    with open(image_path, "rb") as f:
        img_bytes = f.read()
    sender = "local-test"
    print(f"Sending image to {PHONE_BASE_URL}/assess ...")
    _print_reply(handle_image(sender, img_bytes, question))
    if pick:
        print(f"\nReplying with: {pick}")
        _print_reply(handle_text(sender, pick))


def run_local_test_text(text: str):
    print(f"Sending text to {PHONE_BASE_URL}/describe ...")
    _print_reply(handle_text("local-test", text))


if __name__ == "__main__":
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    if len(sys.argv) > 1 and sys.argv[1] == "test":
        run_local_test(
            sys.argv[2] if len(sys.argv) > 2 else "",
            sys.argv[3] if len(sys.argv) > 3 else "",
            sys.argv[4] if len(sys.argv) > 4 else "",
        )
    elif len(sys.argv) > 1 and sys.argv[1] == "test-text":
        run_local_test_text(sys.argv[2] if len(sys.argv) > 2 else "")
    else:
        import uvicorn
        uvicorn.run("relay:app", host="0.0.0.0", port=8000, reload=True)
