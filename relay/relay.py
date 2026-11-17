import os
import sys
import asyncio
import threading
import requests
from fastapi import FastAPI, Request, BackgroundTasks, HTTPException
from fastapi.responses import PlainTextResponse

app = FastAPI()

VERIFY_TOKEN = os.getenv("VERIFY_TOKEN", "")
WHATSAPP_TOKEN = os.getenv("WHATSAPP_TOKEN", "")
PHONE_NUMBER_ID = os.getenv("PHONE_NUMBER_ID", "")
ASSESS_URL = os.getenv("ASSESS_URL", "http://localhost:8080/assess")

processed_message_ids = set()
processed_lock = threading.Lock()
request_lock = asyncio.Lock()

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

async def process_webhook_payload(body: dict):
    try:
        for entry in body.get("entry", []):
            for change in entry.get("changes", []):
                value = change.get("value", {})
                messages = value.get("messages", [])
                for msg in messages:
                    msg_id = msg.get("id")
                    if not msg_id:
                        continue
                    with processed_lock:
                        if msg_id in processed_message_ids:
                            continue
                        processed_message_ids.add(msg_id)

                    sender = msg.get("from")
                    msg_type = msg.get("type")

                    if msg_type == "text":
                        reply = "Please send a photo of a meal with an optional question/caption to get nutritional assessment."
                        await send_whatsapp_message(sender, reply)
                    elif msg_type == "image":
                        image_info = msg.get("image", {})
                        media_id = image_info.get("id")
                        caption = image_info.get("caption", "")

                        if not media_id:
                            continue

                        reply = await handle_image_assessment(media_id, caption)
                        await send_whatsapp_message(sender, reply)
    except Exception as e:
        print(f"Error processing webhook payload: {e}")

async def handle_image_assessment(media_id: str, question: str) -> str:
    async with request_lock:
        try:
            # 1. Fetch media URL from Meta Graph API
            url_endpoint = f"https://graph.facebook.com/v23.0/{media_id}"
            headers = {"Authorization": f"Bearer {WHATSAPP_TOKEN}"}

            resp = await asyncio.to_thread(requests.get, url_endpoint, headers=headers, timeout=30)
            if resp.status_code != 200:
                return "Could not retrieve image information from WhatsApp. Please try again."

            media_data = resp.json()
            download_url = media_data.get("url")
            if not download_url:
                return "Could not download image from WhatsApp."

            # 2. Download file into memory only (never to disk)
            img_resp = await asyncio.to_thread(requests.get, download_url, headers=headers, timeout=60)
            if img_resp.status_code != 200:
                return "Failed to download image content."
            img_bytes = img_resp.content

            # 3. POST as multipart image with question to ASSESS_URL
            files = {"image": ("image.jpg", img_bytes, "image/jpeg")}
            data = {"question": question} if question else {}

            assess_resp = await asyncio.to_thread(
                requests.post, ASSESS_URL, files=files, data=data, timeout=120
            )

            if assess_resp.status_code == 429:
                return "The assessment service is currently busy. Please try again shortly."
            if assess_resp.status_code == 503:
                return "The AI model is not loaded on the device yet. Please open the app and load a model."
            if assess_resp.status_code != 200:
                return f"Assessment service returned error status {assess_resp.status_code}."

            result = assess_resp.json()
            return build_reply_from_assess_json(result)

        except requests.exceptions.RequestException:
            return "Could not connect to the assessment service on the device. Please ensure the app is open and running."
        except Exception as e:
            return f"An error occurred during assessment: {e}"

def build_reply_from_assess_json(data: dict) -> str:
    needs_description = data.get("needs_description", False)
    if needs_description:
        return "I’m not sure what this food is. Please send a clearer photo or describe the meal in text."

    foods = data.get("foods", [])
    top_food = foods[0] if foods else {}
    label = top_food.get("label", "Unknown").replace("_", " ")
    conf = int(top_food.get("confidence", 0.0) * 100)

    nutrition = data.get("nutrition")
    nutrition_str = ""
    if nutrition and isinstance(nutrition, dict):
        portion_g = nutrition.get("portion_g", 100)
        scale = portion_g / 100.0
        cal = int(nutrition.get("calories", 0) * scale)
        prot = round(nutrition.get("protein", 0.0) * scale, 1)
        carbs = round(nutrition.get("carbs", 0.0) * scale, 1)
        fat = round(nutrition.get("fat", 0.0) * scale, 1)
        nutrition_str = f"Nutrition for typical portion ({portion_g}g): {cal} kcal, {prot}g protein, {carbs}g carbs, {fat}g fat."
    else:
        nutrition_str = "Nutrition data not available for this food."

    reply_text = data.get("reply", "")
    disclaimer = data.get("disclaimer", "This is general guidance, not medical advice.")

    parts = [
        f"Food: {label} ({conf}% sure)",
        nutrition_str,
        reply_text,
        disclaimer
    ]
    return "\n\n".join([p for p in parts if p])

async def send_whatsapp_message(to_number: str, message_body: str):
    if not WHATSAPP_TOKEN or not PHONE_NUMBER_ID:
        print("WhatsApp credentials not configured. Cannot send message.")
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
        await asyncio.to_thread(requests.post, api_url, json=payload, headers=headers, timeout=30)
    except Exception as e:
        print(f"Failed to send WhatsApp message: {e}")

def run_local_test(image_path: str, question: str):
    if not os.path.exists(image_path):
        print(f"Error: Image file not found at {image_path}")
        sys.exit(1)

    try:
        with open(image_path, "rb") as f:
            img_bytes = f.read()

        files = {"image": ("image.jpg", img_bytes, "image/jpeg")}
        data = {"question": question} if question else {}

        print(f"Sending request to {ASSESS_URL}...")
        resp = requests.post(ASSESS_URL, files=files, data=data, timeout=120)
        if resp.status_code != 200:
            print(f"Error: Assess server returned status {resp.status_code}: {resp.text}")
            sys.exit(1)

        result = resp.json()
        reply = build_reply_from_assess_json(result)
        print("\n--- WhatsApp Reply ---")
        print(reply)
        print("----------------------")
    except Exception as e:
        print(f"Test failed: {e}")
        sys.exit(1)

if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "test":
        img_path = sys.argv[2] if len(sys.argv) > 2 else ""
        q = sys.argv[3] if len(sys.argv) > 3 else ""
        run_local_test(img_path, q)
    else:
        import uvicorn
        uvicorn.run("relay:app", host="0.0.0.0", port=8000, reload=True)
