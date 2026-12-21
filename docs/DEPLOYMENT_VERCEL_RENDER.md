# Deploying FOG MODE: Vercel (Frontend) + Render / Railway (Java 21 Backend)

This hybrid cloud setup keeps your **real Java 21 (Amazon Corretto) backend** live in the cloud while serving the fast static UI from **Vercel**.

---

## Step 1: Deploy the Java 21 Backend on Render (Free Tier)

1. Go to **https://render.com** and sign in with **GitHub**.
2. Click **New + → Blueprint** (or **New + → Web Service**).
3. Select your repository: **`Saranya-777/FOG-MODE`**.
   - If using **Blueprint**, Render automatically reads `render.yaml` and `Dockerfile`.
   - If using **Web Service**, choose **Docker** runtime and **Free** plan.
4. Click **Apply / Create Web Service** and wait ~2 minutes.
5. Copy your live backend URL (for example: `https://fog-mode-api.onrender.com`).
6. Test it in your browser by opening:
   `https://<your-render-url>/api/health`
   (You should see `"status":"UP"`.)

> **Railway alternative:** Sign in at https://railway.app → **New Project → Deploy from GitHub Repo → `Saranya-777/FOG-MODE`**. Railway automatically detects `Dockerfile` and injects `PORT`. Generate a public domain in **Settings → Networking**.

---

## Step 2: Update the Backend URL in `vercel.json` (Only if your URL differs)

If your Render/Railway URL is NOT `https://fog-mode-api.onrender.com`, update the `destination` in `vercel.json`:

```json
"rewrites": [
  {
    "source": "/api/:path*",
    "destination": "https://<your-real-backend-url>/api/:path*"
  }
]
```

Commit & push that one-line change to `main` (Vercel auto-redeploys).

---

## Step 3: Deploy the Frontend on Vercel

1. Go to **https://vercel.com** and sign in with **GitHub**.
2. Click **Add New → Project** and import **`Saranya-777/FOG-MODE`**.
3. Keep default settings — Vercel reads `vercel.json` automatically (`outputDirectory: "frontend"`).
4. Click **Deploy** (~20 seconds).
5. Open your live `.vercel.app` URL and test:
   - Landing page & images load
   - Dashboard loads seeded journeys from the live Java 21 backend
   - **✦ Sample Journey** creates & analyzes a journey end-to-end

---

## Notes for Reviewers / Internship Submission

- **First-load wake-up:** Render free tier sleeps after ~15 minutes of inactivity; the first API call may take ~30–50 seconds to wake up. Open the URL once before your demo/review if needed.
- **Data persistence:** Local demo storage inside the container resets when the container redeploys. For durable production storage, deploy `infrastructure/template.yaml` (AWS Lambda + API Gateway + DynamoDB + Cognito).
- **Optional real Claude AI:** Add `ANTHROPIC_API_KEY` in Render/Railway **Environment Variables** (never in Vercel frontend env vars).
