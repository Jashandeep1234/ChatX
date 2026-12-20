
const apiUrl = process.env.NEXT_PUBLIC_API_URL;
const wsUrl = process.env.NEXT_PUBLIC_WS_URL;
const googleClientId =
  process.env.NEXT_PUBLIC_GOOGLE_CLIENT_ID;

if (!apiUrl || !wsUrl || !googleClientId) {
  throw new Error("Missing required environment variables");
}

export const env = {
  apiUrl: apiUrl.replace(/\/$/, ""),
  wsUrl: wsUrl.replace(/\/$/, ""),
  googleClientId,
} as const;
