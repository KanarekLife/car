import "@fontsource/overpass/latin-400.css";
import "@fontsource/overpass/latin-ext-400.css";
import "@fontsource/overpass/latin-600.css";
import "@fontsource/overpass/latin-ext-600.css";
import "@fontsource/overpass/latin-700.css";
import "@fontsource/overpass/latin-ext-700.css";
import "@fontsource/overpass/latin-800.css";
import "@fontsource/overpass/latin-ext-800.css";
import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App } from "./App";
import "./tokens.css";
import "./styles.css";

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
