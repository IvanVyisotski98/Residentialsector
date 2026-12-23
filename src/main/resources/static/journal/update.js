"use strict";

// Версия подставляется при сборке, поэтому вкладка знает, с каким выпуском она открыта.
(() => {
  const current = "@JOURNAL_VERSION@";
  const valid = /^[0-9a-f]{64}$/;
  if (!valid.test(current)) return;

  const notice = document.getElementById("update-notice");
  const guard = "journal-last-auto-update";
  const url = new URL(location.href);
  if (url.searchParams.get("ui") === current) {
    url.searchParams.delete("ui");
    history.replaceState(history.state, "", url);
  }

  let checking = false, navigating = false, pending = "", timer, lastInput = 0;
  for (const id of ["filters","staff-filter","activity-filter"]) {
    const form = document.getElementById(id);
    form.addEventListener("input", () => { form.dataset.unapplied = "true"; });
    form.addEventListener("reset", () => { delete form.dataset.unapplied; });
  }
  document.addEventListener("input", () => { lastInput = Date.now(); });
  function busy() {
    return pendingRequests > 0 || exporting || Date.now() - lastInput < 2000 ||
      !document.getElementById("account-form").hidden ||
      document.querySelector("dialog[open], .council-picker button:not([hidden])") ||
      [...document.querySelectorAll("form[data-unapplied]")].some(form => !form.closest("[hidden]")) ||
      (!document.getElementById("signin").hidden &&
        (document.getElementById("login").value || document.getElementById("password").value ||
          document.getElementById("login-code").value));
  }

  function notify(message) {
    if (notice.textContent !== message) notice.textContent = message;
    notice.hidden = !message;
  }
  function schedule() {
    clearTimeout(timer);
    timer = setTimeout(() => {
      if (!pending || document.hidden || !navigator.onLine) return;
      if (busy()) {
        notify("Доступна новая версия. Завершите ввод или закройте форму, чтобы сайт обновился автоматически.");
        schedule();
      } else {
        // Убедиться, что после заполнения формы сервер по-прежнему отдаёт новый выпуск.
        void check(true);
      }
    }, 2000);
  }
  function reload(next) {
    // При смене серверов промежуточный ответ не должен вызвать цикл перезагрузок.
    if (url.searchParams.get("ui") === next && performance.now() < 60000) {
      notify("Сервер завершает обновление. Сайт автоматически проверит версию ещё раз.");
      return;
    }
    try {
      const now = Date.now();
      if (now - Number(sessionStorage.getItem(guard)) < 60000) return;
      sessionStorage.setItem(guard, String(now));
    } catch { /* При отключённом хранилище остаётся проверка параметра ui. */ }
    navigating = true;
    const target = new URL(location.href);
    target.searchParams.set("ui", next);
    location.replace(target.href);
  }
  async function check(confirm = false) {
    if (checking || navigating || document.hidden || !navigator.onLine) return;
    checking = true;
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 10000);
    try {
      const response = await fetch("/journal/version.txt", {
        cache:"no-store", mode:"same-origin", credentials:"omit", redirect:"error", signal:controller.signal
      });
      if (!response.ok) return;
      const next = (await response.text()).trim();
      if (!valid.test(next) || document.hidden || !navigator.onLine) return;
      if (next === current) {
        clearTimeout(timer);
        pending = "";
        notify("");
      } else if (confirm && pending === next && !busy()) {
        reload(next);
      } else {
        pending = next;
        schedule();
      }
    } catch {
      // Сетевой сбой не должен скрывать текущий экран или завершать сеанс.
    } finally {
      clearTimeout(timeout);
      checking = false;
    }
  }

  const checkVisible = () => void check();
  document.addEventListener("visibilitychange", checkVisible);
  window.addEventListener("focus", checkVisible);
  window.addEventListener("online", checkVisible);
  window.addEventListener("pageshow", () => { navigating = false; checkVisible(); });
  window.addEventListener("pagehide", () => clearTimeout(timer));
  setInterval(checkVisible, 60000);
})();
