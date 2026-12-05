# NutriLens

NutriLens is a food and nutrition assistant that runs fully on an Android phone. You send it a photo of your meal or a question, and it tells you what the food is, its calories, protein, carbs, fat and fibre, and gives a short tip. It works inside the app and through WhatsApp.

I built it for my Professional Experience Computing Project (MOD009764) at Anglia Ruskin University.

Every reply ends with: **"This is general advice, not medical advice."** NutriLens does not diagnose anything or give medicine doses.

## What it can do

- **Recognise food from a photo** using an on-device food classifier. If it is not sure (under 60%), it shows the top 3 guesses and lets you pick one.
- **Show nutrition** for the portion you ate: typical portion, a size like "small", "large" or "half plate", or an exact amount like "300 g".
- **Give a short tip** written by **Llama 3.2 1B Instruct**, running on the phone with **ExecuTorch** (XNNPACK backend).
- **Personalise advice** with an on-device profile: goal (weight loss, diabetes-friendly, high protein), vegetarian, and allergies. For example, send "I'm allergic to nuts".
- **Suggest a lighter swap** from the same type of food (for example fries → garden salad).
- **Handle bad input safely:**
  - non-food photos get "This looks like a non-food item"
  - dark, too bright or blurry photos get a request for a clearer photo
  - empty or very large files, and portions like 0 g or 20 kg, are rejected
  - emergencies (e.g. "chest pain") are directed to emergency services
  - questions about medicine doses or diagnosis are politely refused
- **WhatsApp:** send a photo or a question to the WhatsApp number and get the same answer.
- **Share:** share a photo from WhatsApp into the app, or share a nutrition card from the app to WhatsApp.

All the health rules (verdicts, warnings, portions, swaps) are fixed rules with unit tests. Llama only writes one short sentence, and that sentence is checked before it is shown.

## How it works

```
WhatsApp user → Meta Cloud API → FastAPI relay (laptop) → adb port forward → Android phone
                                                                             (checks, classifiers, Llama)
```

- The **Android app** (Kotlin, Jetpack Compose) has the two vision models, the Llama model, and a small HTTP server on the phone (port 8080).
- The **relay** (`relay/relay.py`, Python FastAPI) receives WhatsApp messages and passes them to the phone. It only formats the replies; all the food logic runs on the phone.
- Health profiles are stored only on the phone. WhatsApp users are identified by a salted one-way hash, not their phone number.

## Project folders

| Folder | What is in it |
|---|---|
| `app/` | The Android app (code, models in `app/src/main/assets/`, unit tests in `app/src/test/`) |
| `relay/` | The WhatsApp relay and its tests |
| `training/` | `food101_baseline.ipynb`: my Food-101 training experiment in Google Colab |
| `docs/` | Notes on exporting models for different phone chips (from the original demo) |

## How to run it

### 1. Get the Llama model onto the phone
I followed Arm's learning path *"Build a customer support chatbot on Android with Llama and ExecuTorch"*. I exported Llama 3.2 1B Instruct to a 4-bit `.pte` file in WSL Ubuntu, then copied the model and tokenizer to the phone:

```bash
adb shell mkdir -p /data/local/tmp/llama
adb push llama3_1B_kv_sdpa_xnn_qe_4_64_1024_embedding_4bit.pte /data/local/tmp/llama/
adb push tokenizer.model /data/local/tmp/llama/
```

### 2. Build and install the app
On Windows, from the project folder in Git Bash (I used JDK 20; Android Studio's built-in Java 25 is too new for this Gradle version):

```bash
JAVA_HOME="C:/Program Files/Java/jdk-20" ./gradlew installDebug
```

Then open the app, go to Settings, pick the `.pte` file and `tokenizer.model`, set the model type to Llama 3 and press **Load Model**. Keep the app on the chat screen so the phone server is running.

### 3. Run the WhatsApp relay (optional)
```bash
pip install -r relay/requirements.txt
adb forward tcp:8080 tcp:8080
```

Set these environment variables (from the Meta developer dashboard), then start the relay:

| Variable | Meaning |
|---|---|
| `VERIFY_TOKEN` | Any secret word you also enter in Meta's webhook settings |
| `WHATSAPP_TOKEN` | Access token from Meta (the temporary one expires after 24 hours) |
| `PHONE_NUMBER_ID` | Your WhatsApp test number ID |

```bash
python relay/relay.py
```

Expose port 8000 to the internet (I used a Cloudflare tunnel: `cloudflared tunnel --url http://localhost:8000`) and put `https://<your-tunnel>/webhook` as the callback URL in Meta's WhatsApp settings.

To test without WhatsApp:
```bash
cd relay
python relay.py test-text "I had a burger and fries"
python relay.py test path/to/photo.jpg "large"
```

## Tests

```bash
JAVA_HOME="C:/Program Files/Java/jdk-20" ./gradlew testDebugUnitTest
cd relay && python -m unittest test_relay
```

There are 83 Kotlin tests (74 for this project) and 19 Python tests. They cover the safety rules, food matching, input checks, portions, the health profile, swaps and the WhatsApp reply format.

## Results

- Llama 3.2 1B ran at about 12–14 tokens per second on my phone (Vivo V2060, Android 13).
- A text answer through WhatsApp took about 5–10 seconds.
- In my photo tests, all 12 non-food images were stopped from getting food guesses.
- Food-101 baseline (MobileNetV2, 2 epochs, Google Colab T4): **61.9% top-1** and **85.8% top-5** accuracy on the test set. This model is an experiment and is not used in the app yet.

## Limitations

- The nutrition table only has 57 foods.
- The app's food classifier was not trained by me, and my photo test set is small.
- WhatsApp needs a laptop running the relay and a tunnel, plus the phone connected with adb.
- This is a student project, not a medical device.

## Credits

- Based on Meta's **ExecuTorch Llama Android demo** (BSD licence).
- **Llama 3.2** by Meta, used under the Llama 3.2 Community License.
- **MobileNet v1** (TensorFlow) for the food/non-food check.
- Nutrition values are based on **USDA FoodData Central**.
- Dataset for the training experiment: **Food-101** (Bossard et al., 2014).

## Use of AI tools

I used Anthropic's **Claude Code** as a coding assistant during this project. It helped write the unit tests. I tested every phase on my phone, and checked the results. This is declared in my project report, following my university's AI policy.
