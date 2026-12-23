"use strict";

// Устанавливаем палитру до загрузки стилей и первой отрисовки страницы.
(() => {
  const key = "journal-theme";
  const system = window.matchMedia("(prefers-color-scheme: dark)");
  const root = document.documentElement;
  const meta = document.querySelector('meta[name="theme-color"]');
  let choice, button;

  function apply(value) {
    choice = value === "dark" || value === "light" ? value : null;
    const dark = choice ? choice === "dark" : system.matches;
    root.dataset.theme = dark ? "dark" : "light";
    meta.content = dark ? "#162630" : "#ffffff";
    if (button) {
      button.title = dark ? "Включить светлую тему" : "Включить тёмную тему";
      button.setAttribute("aria-label", button.title);
    }
  }

  try { choice = localStorage.getItem(key); } catch { /* Выбор действует в текущей вкладке. */ }
  apply(choice);
  system.addEventListener("change", () => { if (!choice) apply(null); });
  window.addEventListener("storage", event => {
    if (event.key === key || event.key === null) apply(event.newValue);
  });
  document.addEventListener("DOMContentLoaded", () => {
    button = document.getElementById("theme-toggle");
    apply(choice);
    button.addEventListener("click", () => {
      apply(root.dataset.theme === "dark" ? "light" : "dark");
      try { localStorage.setItem(key, choice); } catch { /* Хранилище отключено. */ }
    });
  });
})();
