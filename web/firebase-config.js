import { initializeApp } from "https://www.gstatic.com/firebasejs/11.6.1/firebase-app.js";
import { getAuth, GoogleAuthProvider } from "https://www.gstatic.com/firebasejs/11.6.1/firebase-auth.js";
import {
  initializeFirestore,
  persistentLocalCache,
  persistentMultipleTabManager
} from "https://www.gstatic.com/firebasejs/11.6.1/firebase-firestore.js";

export const FIRESTORE_DATABASE_ID =
  "ai-studio-android-tutorsyn-8a71fca2-7562-4d18-8b8d-db8c64094061";

// Mirrors app/google-services.json project configuration for 1:1 Android <-> Web sync
export const firebaseConfig = {
  apiKey: "AIzaSyCVTPjDs_FwG-KguijQIe0azCCwIf916ho",
  authDomain: "gen-lang-client-0140437376.firebaseapp.com",
  projectId: "gen-lang-client-0140437376",
  storageBucket: "gen-lang-client-0140437376.firebasestorage.app",
  messagingSenderId: "538044083968",
  appId: "1:538044083968:web:5a8f4c12c04c8c7e9d0a11"
};

export const app = initializeApp(firebaseConfig);
export const auth = getAuth(app);
export const googleProvider = new GoogleAuthProvider();

// Must pass named FIRESTORE_DATABASE_ID as 3rd argument so Web & Android read/write the exact same DB
export const db = initializeFirestore(
  app,
  {
    localCache: persistentLocalCache({
      tabManager: persistentMultipleTabManager()
    })
  },
  FIRESTORE_DATABASE_ID
);
