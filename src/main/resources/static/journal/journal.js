"use strict";

const $ = id => document.getElementById(id);
const labels = { RESIDENTIAL: "Жилое", VACANT: "Пустующее", ABANDONED: "Заброшенное" };
const channel = typeof BroadcastChannel === "function" ? new BroadcastChannel("journal-session") : null;
let overview = null, overviewTurn = 0, selectedCategory = "ALL";
const metrics = Array.from(document.querySelectorAll(".metric"));
const formatCount = value => value.toLocaleString("ru-RU");
const defaultFilters = {category:"ALL", query:"", status:null, order:"NEWEST", from:null, through:null};
let territoryNames = {}, councilNames = {}, viewerRole = "";
let managementOwner = null, managementTurn = 0, managementPage = 0, managementQuery = "";
let staffPage = 0, staffTurn = 0;
let generation = 0, page = 0, pages = 0, filters = defaultFilters;
let listRequest = 0, cardRequest = 0, idleTimer;
let requests = new AbortController();
const logoutFlag = "journal-logout-pending";

function reset() {
  generation++;
  $("android-apk").hidden = $("android-message").hidden = true;
  $("android-apk").disabled = false;
  resetSecurity();
  closeManagement();
  resetOverview();
  resetAdmin();
  exportAllowed = exporting = false;
  exportCount = 0;
  updateExport();
  staffTurn++;
  staffPage = 0;
  $("staff").hidden = $("account-form").hidden = $("staff-pager").hidden = true;
  $("account-form").reset();
  $("new-account").disabled = false;
  $("staff-list").replaceChildren();
  $("staff-message").textContent = $("staff-count").textContent = $("role-label").textContent = "";
  $("journal-title").textContent = "Журнал участка";
  listRequest++;
  cardRequest++;
  requests.abort();
  requests = new AbortController();
  clearTimeout(idleTimer);
  if ($("detail").open) $("detail").close();
  $("detail-fields").replaceChildren();
  $("detail-title").textContent = "";
  $("detail-message").textContent = "";
  $("rows").replaceChildren();
  $("table").hidden = $("pager").hidden = true;
  $("list-message").textContent = $("count").textContent = "";
  $("employee").textContent = $("department").textContent = "";
  $("filters").reset();
  setRangeVisibility(false);
  $("freshness").hidden = true;
  $("received-at").textContent = "";
  $("received-at").removeAttribute("datetime");
  $("login-form").reset();
  $("otp-entry").open = false;
  $("password").type = "password";
  $("reveal").textContent = "Показать";
  $("reveal").setAttribute("aria-label", "Показать пароль");
  $("reveal").setAttribute("aria-pressed", "false");
  $("enter").disabled = false;
  page = pages = 0;
  filters = defaultFilters;
  $("journal").hidden = $("account").hidden = $("signin").hidden = true;
  $("header-caption").hidden = false;
}
function signIn(message = "") {
  reset();
  $("startup").hidden = true;
  $("signin").hidden = false;
  $("login-message").textContent = message;
  $("login").focus({preventScroll:true});
}
let pendingRequests = 0;
async function api(path, method = "GET", data, binary = false) {
  pendingRequests++;
  try {
    return await sendRequest(path, method, data, binary);
  } finally {
    pendingRequests--;
  }
}
async function sendRequest(path, method, data, binary) {
  const response = await fetch("/web/" + path, {
    method, credentials: "same-origin", mode: "same-origin", cache: "no-store", redirect: "error",
    signal: requests.signal,
    headers: data === undefined ? {"X-Journal-Request":"1"} : {"X-Journal-Request":"1", "Content-Type":"application/json"},
    body: data === undefined ? undefined : JSON.stringify(data)
  });
  if (!response.ok) throw Object.assign(new Error(), {
    status: response.status, retryAfter: Number(response.headers.get("Retry-After"))
  });
  return response.status === 204 ? null : binary ? response.blob() : response.json();
}
function armIdle() {
  clearTimeout(idleTimer);
  idleTimer = setTimeout(() => { void logout("Сеанс завершён. Войдите снова."); }, 20 * 60 * 1000);
}
function report(error, target, fallback) {
  if (error.name === "AbortError") return;
  if (error.status === 401) signIn("Сеанс завершён. Войдите снова.");
  else $(target).textContent = fallback;
}
function showEmployee(person) {
  $("startup").hidden = $("signin").hidden = $("header-caption").hidden = true;
  $("account").hidden = false;
  $("role-label").textContent = person.roleLabel || "";
  viewerRole = person.role;
  void showAndroidRelease();
  startSecurity();
  exportAllowed = person.canExport === true;
  const admin = person.role === "ADMIN";
  $("staff").hidden = !admin;
  $("journal").hidden = admin;
  $("employee").textContent = person.fullName;
  if (admin) {
    void loadSummary();
    $("staff-welcome").textContent = "Добро пожаловать, " + person.fullName + "! · " + person.position;
    const version = generation;
    void loadTerritories().then(()=>{ if (generation === version) void staffList(0); });
    $("staff-title").focus({preventScroll:true});
    armIdle();
    return;
  }
  $("journal-title").textContent = "Добро пожаловать, " + person.fullName + "!";
  $("department").textContent = [person.position || person.roleLabel, person.department,
    person.role !== "OFFICER" ? "Только просмотр карточек" : ""].filter(Boolean).join(" · ");
  void loadOverview();
  $("journal-title").focus({preventScroll:true});
  armIdle();
  void loadPage(0);
}
async function showAndroidRelease() {
  const gen = generation;
  const button = $("android-apk");
  const status = $("android-message");
  try {
    const info = await api("android");
    if (!info || gen !== generation) return;
    button.textContent = "Скачать для Android · " + info.name;
    button.hidden = false;
    button.onclick = async () => {
      button.disabled = true;
      status.textContent = "Загружаем приложение и проверяем файл…";
      status.hidden = false;
      try {
        const file = await api("android/" + info.code, "GET", undefined, true);
        const checksum = await crypto.subtle.digest("SHA-256", await file.arrayBuffer());
        const hex = Array.from(new Uint8Array(checksum), b => b.toString(16).padStart(2, "0")).join("");
        if (file.size !== info.bytes || hex !== info.sha256) throw new Error();
        if (gen !== generation) return;
        const link = document.createElement("a");
        link.href = URL.createObjectURL(file);
        link.download = "ResidentialSector-" + info.name + ".apk";
        document.body.append(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(link.href), 60000);
        status.textContent = "Файл проверен. Откройте его на телефоне и выберите «Обновить». Прежнюю версию удалять не нужно. Если установка запрещена, обратитесь к администратору.";
      } catch (error) {
        if (gen !== generation) return;
        report(error, "android-message", "Загрузка прервалась. Проверьте сеть и повторите попытку.");
        if (error.status === 404) void showAndroidRelease();
      } finally {
        if (gen === generation) button.disabled = false;
      }
    };
  } catch { /* Журнал остаётся доступен, пока сервер обновляется. */ }
}

async function restore() {
  reset();
  const version = generation;
  $("startup").hidden = false;
  if (localStorage.getItem(logoutFlag)) { await logout(); return; }
  try {
    const employee = await api("session");
    if (version === generation) showEmployee(employee);
  } catch (error) {
    if (version === generation) signIn(error.status === 401 ? "" : "Сервер недоступен. Проверьте подключение и повторите вход.");
  }
}
$("login-form").addEventListener("submit", async event => {
  event.preventDefault();
  const version = generation;
  const input = {login: $("login").value.trim(), password: $("password").value, code: $("login-code").value.trim()};
  $("login-code").value = "";
  $("password").value = "";
  $("login-message").textContent = "";
  $("enter").disabled = true;
  try {
    const employee = await api("session", "POST", input);
    if (version !== generation) return;
    localStorage.removeItem(logoutFlag);
    channel?.postMessage("changed");
    reset();
    showEmployee(employee);
  } catch (error) {
    if (version !== generation) return;
    const seconds = Number.isInteger(error.retryAfter) && error.retryAfter > 0 ? error.retryAfter : 60;
    if (error.status === 428) $("otp-entry").open = true;
    $("login-message").textContent = error.status === 429
      ? `Слишком много попыток входа. Повторите через ${seconds} с.`
      : error.status === 428 ? "Введите пароль повторно и укажите одноразовый код."
      : error.status === 401 ? "Проверьте логин, пароль и код входа." : "Не удалось связаться с сервером. Повторите вход.";
    $("password").focus();
  } finally { if (version === generation) $("enter").disabled = false; }
});
$("reveal").addEventListener("click", () => {
  const show = $("password").type === "password";
  $("password").type = show ? "text" : "password";
  $("reveal").textContent = show ? "Скрыть" : "Показать";
  $("reveal").setAttribute("aria-label", show ? "Скрыть пароль" : "Показать пароль");
  $("reveal").setAttribute("aria-pressed", String(show));
});
async function logout(message = "") {
  localStorage.setItem(logoutFlag, "1");
  reset();
  const version = generation;
  $("startup").hidden = false;
  $("startup").textContent = "Завершаем сеанс…";
  try {
    await api("session", "DELETE");
    if (version !== generation) return;
    localStorage.removeItem(logoutFlag);
    channel?.postMessage("ended");
    signIn(message);
  } catch {
    if (version === generation) signIn("Данные скрыты. Для завершения сеанса восстановите связь с сервером.");
  }
}
$("logout").addEventListener("click", () => { void logout(); });
window.addEventListener("online", () => { if (localStorage.getItem(logoutFlag)) void logout(); });
window.addEventListener("storage", event => { if (event.key === logoutFlag && event.newValue) signIn(); });
if (channel) channel.onmessage = event => { if (event.data === "ended") signIn(); else if (event.data === "changed") void restore(); };
window.addEventListener("pagehide", reset);
window.addEventListener("pageshow", () => { $("startup").textContent = "Открываем журнал…"; void restore(); });

function element(tag, value, className) {
  const el = document.createElement(tag);
  if (value !== undefined) el.textContent = value;
  if (className) el.className = className;
  return el;
}
function badge(status) {
  return element("span", labels[status] || "Не указано", "chip " + (status || "").toLowerCase());
}
function avatar(person) {
  const icon = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  const use = document.createElementNS(icon.namespaceURI, "use");
  use.setAttribute("href", person ? "#person" : "#house");
  icon.append(use);
  const circle = element("span", undefined, "avatar");
  circle.setAttribute("aria-hidden", "true");
  circle.append(icon);
  return circle;
}
function recordName(record) {
  const status = labels[record.status];
  return record.fullName || (status ? status + " помещение" : "Карточка помещения");
}
function listRow(record) {
  const tr = element("tr");
  const name = recordName(record);
  const first = element("td");
  const identity = element("div", undefined, "resident");
  identity.append(avatar(Boolean(record.fullName)), element("span", name));
  first.append(identity);
  tr.append(first, element("td", record.address || "—"));
  const type = element("td"); type.append(badge(record.status));
  const action = element("button", "Открыть →", "open-record");
  action.type = "button";
  action.setAttribute("aria-label", "Открыть карточку: " + name);
  action.addEventListener("click", () => { void openRecord(record.id); });
  const last = element("td"); last.append(action);
  tr.append(type, element("td", record.date || "—"), last);
  return tr;
}
let exportAllowed = false, exportCount = 0, exporting = false;
function updateExport() {
  const visible = exportAllowed && selectedCategory === "RESIDENTS";
  $("excel").hidden = !visible;
  $("excel").disabled = exporting || !exportCount;
  $("excel-part-label").hidden = !visible || exportCount <= 10000;
  const selector = $("excel-part");
  selector.disabled = exporting;
  if (!visible || !exportCount) selector.replaceChildren();
  if (visible && exportCount > 10000 && !selector.options.length) {
    for (let start = 0; start < exportCount; start += 10000)
      selector.add(new Option(formatCount(start + 1) + " – " + formatCount(Math.min(start + 10000,exportCount)),String(start/10000)));
  }
  $("excel-message").textContent = !visible ? "" : exporting ? "Формируем файл…" :
    exportCount > 10000 ? "Выберите часть списка. Каждый файл содержит полные сведения максимум о 10 000 граждан." :
    exportCount ? "В Excel войдут полные данные граждан со всех страниц по применённым фильтрам." : "";
}
$("filters").addEventListener("input", () => {
  if (!$("excel").hidden) {
    exportCount = 0;
    updateExport();
    $("excel-message").textContent = "Нажмите «Найти», чтобы применить фильтры перед выгрузкой.";
  }
});
$("excel").addEventListener("click", async () => {
  if (!exportAllowed || exporting || filters.category !== "RESIDENTS" || !exportCount) return;
  const part = exportCount > 10000 ? Number($("excel-part").value) : null;
  const range = part == null ? "со всех страниц" : "за выбранную часть списка " + $("excel-part").selectedOptions[0].textContent;
  const version = generation, turn = listRequest;
  const approval = await protectDownload("Полные сведения " + range + ". Найдено граждан — " + formatCount(exportCount) + ".");
  if (!approval || version !== generation || turn !== listRequest || exporting) return;
  exporting = true;
  updateExport();
  let message;
  try {
    const path = "records/excel?expected=" + exportCount + (part == null ? "" : "&part=" + part);
    const file = await api(path,"POST", { filters, ...approval }, true);
    if (version !== generation) return;
    if (!file) { message = "Граждан по этим условиям больше нет. Обновите список."; return; }
    const link = document.createElement("a");
    const url = URL.createObjectURL(file);
    link.href = url;
    link.download = "Граждане-" + minskDay() + (part == null ? "" : "-часть-" + (part + 1)) + ".xlsx";
    document.body.append(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 30000);
    armIdle();
    message = "Зашифрованный файл готов. Проверьте загрузки браузера.";
  } catch (error) {
    if (version !== generation || error.name === "AbortError") return;
    if (error.status === 401) { signIn("Права или сеанс изменились. Войдите снова."); return; }
    message = error.status === 428 ? "Подключите второй фактор в разделе «Безопасность»." :
      error.status === 429 ? "Достигнут лимит. Подождите минуту и попробуйте снова." :
      error.status === 422 ? "Задайте отдельный пароль для файла длиной от 16 до 64 символов." :
      error.status === 403 ? "Выгрузка не подтверждена. Проверьте разрешение, пароль и свежий код." : [409,413].includes(error.status) ?
      "Список изменился. Обновите результаты и повторите выгрузку." : "Не удалось сформировать Excel. Повторите попытку.";
  } finally {
    if (version === generation) {
      exporting = false;
      updateExport();
      if (turn === listRequest && message) $("excel-message").textContent = message;
    }
  }
});

async function loadPage(number) {
  exportCount = 0;
  updateExport();
  const turn = ++listRequest;
  $("rows").replaceChildren();
  $("table").hidden = $("pager").hidden = true;
  $("count").textContent = "";
  $("list-message").hidden = false;
  $("list-message").textContent = "Загружаем записи…";
  try {
    const result = await api("records/search", "POST", {...filters, page:number});
    if (turn !== listRequest) return;
    armIdle();
    if (number > 0 && number >= result.pages) { await loadPage(Math.max(0,result.pages - 1)); return; }
    pages = result.pages; page = number;
    if (filters.category === "RESIDENTS") { exportCount = result.total; updateExport(); }
    const received = new Date();
    $("received-at").dateTime = received.toISOString();
    $("received-at").textContent = received.toLocaleString("ru-RU", {day:"2-digit",month:"2-digit",hour:"2-digit",minute:"2-digit",second:"2-digit"});
    $("freshness").hidden = false;
    $("rows").replaceChildren(...result.records.map(listRow));
    $("count").textContent = "Найдено " + formatCount(result.total);
    $("table").hidden = !result.records.length;
    $("list-message").hidden = Boolean(result.records.length);
    $("list-message").textContent = filters.query || filters.status || filters.from || filters.through ? "По этим условиям записей нет. Измените поиск, период или статус помещения." : "Нет доступных записей. Здесь появятся карточки, отправленные с телефона.";
    $("page-label").textContent = (page + 1) + " из " + pages;
    $("prev").disabled = page === 0;
    $("next").disabled = page + 1 >= pages;
    $("pager").hidden = pages <= 1;
  } catch (error) { if (turn === listRequest) report(error, "list-message", "Не удалось загрузить журнал. Проверьте связь и нажмите «Обновить»."); }
}
function calendarDate(date) {
  const pad = number => String(number).padStart(2, "0");
  return [date.getFullYear(), pad(date.getMonth()+1), pad(date.getDate())].join("-");
}
function setRangeVisibility(custom) {
  $("date-range").hidden = !custom;
  $("date-from").disabled = $("date-through").disabled = !custom;
  $("date-through").setCustomValidity("");
}
function validateRange() {
  const invalid = $("period").value === "custom" && $("date-through").value && $("date-from").value > $("date-through").value;
  $("date-through").setCustomValidity(invalid ? "Дата окончания должна быть не раньше даты начала." : "");
}
function applyFilters(keepPage = false) {
  validateRange();
  if (!$("filters").reportValidity()) return;
  const period = $("period").value;
  const today = new Date();
  const first = new Date(today);
  if (period === "week") first.setDate(first.getDate() - 6);
  const next = {category:selectedCategory, query:$("query").value.trim(), status:$("status").value || null, order:$("order").value, from:null, through:null};
  if (period === "today" || period === "week") {
    next.from = calendarDate(first); next.through = calendarDate(today);
  } else if (period === "custom") {
    next.from = $("date-from").value; next.through = $("date-through").value;
  }
  delete $("filters").dataset.unapplied;
  const target = keepPage && Object.keys(next).every(key => next[key] === filters[key]) ? page : 0;
  filters = next;
  void loadPage(target);
}
$("filters").addEventListener("submit", event => { event.preventDefault(); applyFilters(); });
$("status").addEventListener("change", () => applyFilters());
$("order").addEventListener("change", () => applyFilters());
$("period").addEventListener("change", () => {
  const custom = $("period").value === "custom";
  setRangeVisibility(custom);
  if (custom) $("date-from").focus(); else applyFilters();
});
$("date-range").addEventListener("input", validateRange);
$("refresh").addEventListener("click", () => { void loadOverview(); applyFilters(true); });
$("prev").addEventListener("click", () => { if (page > 0) void loadPage(page - 1); });
$("next").addEventListener("click", () => { if (page + 1 < pages) void loadPage(page + 1); });
$("close").addEventListener("click", () => $("detail").close());
$("detail").addEventListener("close", () => { cardRequest++; $("detail-fields").replaceChildren(); $("detail-title").textContent = $("detail-message").textContent = ""; });
async function openRecord(id) {
  const turn = ++cardRequest;
  $("detail-caption").textContent = "Карточка записи";
  $("detail-avatar").replaceChildren();
  $("detail-title").textContent = "Загрузка…";
  $("detail-message").textContent = "";
  $("detail-fields").replaceChildren();
  $("detail").showModal();
  try {
    const detail = await api("records/" + encodeURIComponent(id));
    if (turn !== cardRequest || !$("detail").open) return;
    armIdle();
    const r = detail.record;
    $("detail-caption").textContent = r.fullName ? "Карточка гражданина" : "Карточка помещения";
    $("detail-avatar").replaceChildren(avatar(Boolean(r.fullName)));
    $("detail-title").textContent = recordName(r);
    $("detail-message").textContent = r.address || "Адрес не указан";
    const list = element("dl");
    const fields = [["Статус помещения", badge(r.status)], ["Дата обхода",r.date]];
    if (r.status === "RESIDENTIAL" || r.fullName) {
      fields.push(["Дата рождения",detail.birthDate], ["Пол", {MALE:"Мужской",FEMALE:"Женский"}[detail.sex]],
        ["Телефон",detail.phone], ["Место работы",detail.workPlace], ["Владелец оружия",detail.hasWeapon ? "Да" : "Нет"]);
    }
    if (r.status === "RESIDENTIAL") {
      fields.push(["На учёте как притон",detail.isWatchListed ? "Да" : "Нет"], ["Проживающие",detail.residentsInfo]);
    }
    fields.push(["Заметки",detail.notes]);
    for (const [label, value] of fields) {
      const field = element("div", undefined, "field");
      const content = element("dd");
      content.append(value || "—");
      field.append(element("dt", label), content);
      list.append(field);
    }
    $("detail-fields").append(list);
  } catch (error) {
    if (turn !== cardRequest) return;
    $("detail-title").textContent = "Карточка записи";
    report(error, "detail-message", error.status === 404 ? "Карточка больше недоступна." : "Не удалось загрузить карточку. Закройте её и попробуйте снова.");
  }
}

let editing = null, eventPage = 0, eventTurn = 0, summaryTurn = 0;
const clock = new Intl.DateTimeFormat("ru-RU", {timeZone:"Europe/Minsk", dateStyle:"short", timeStyle:"medium"});
const minskDay = () => new Intl.DateTimeFormat("sv-SE", {timeZone:"Europe/Minsk"}).format(new Date());
for (const opt of $("staff-role").options) $("role-filter").append(opt.cloneNode(true));

let mobileFilter = null;
const mobileButtons = Array.from(document.querySelectorAll("[data-mobile]"));
function setMobileFilter(value) {
  mobileFilter = value;
  for (const button of mobileButtons) button.setAttribute("aria-pressed", String(value === button.dataset.mobile));
}
for (const button of mobileButtons) button.onclick = () => {
  const next = mobileFilter === button.dataset.mobile ? null : button.dataset.mobile;
  setMobileFilter(next);
  if (next && $("role-filter").value === "ADMIN") $("role-filter").value = "";
  if (next) $("block-filter").value = "false";
  else $("block-filter").value = "";
  void staffList(0);
};
function showMobileSummary(summary) {
  $("mobile-summary").hidden = !summary;
  if (!summary) return;
  $("mobile-heading").textContent = summary.release ? "Android · версия " + summary.release : "Приложение Android";
  $("mobile-total").textContent = "Обновились " + formatCount(summary.current) + " из " + formatCount(summary.active) + " сотрудников";
  $("mobile-progress").max = Math.max(1,summary.active);
  $("mobile-progress").value = summary.current;
  $("mobile-days").textContent = summary.days;
  for (const key of ["current","outdated","unknown"]) $("mobile-" + key).textContent = formatCount(summary[key]);
}
function resetAdmin() {
  setMobileFilter(null);
  $("mobile-summary").hidden = true;
  $("mobile-summary").querySelector("details").open = false;
  for (const id of ["mobile-heading","mobile-total","mobile-current","mobile-outdated","mobile-unknown"]) $(id).textContent = "";
  $("mobile-progress").value = 0;
  eventTurn++; summaryTurn++;
  editing = null;
  $("staff-filter").reset();
  $("activity-filter").reset();
  $("events").replaceChildren();
  $("event-operation").replaceChildren(new Option("Все действия",""));
  for (const id of ["event-message","event-count","event-page","admin-message","staff-page"]) $(id).textContent = "";
  for (const id of ["account-total","blocked-total","entry-total","export-total"]) $(id).textContent = "—";
  $("event-pager").hidden = true;
  switchPanel(false);
}
function switchPanel(activity) {
  $("accounts-panel").hidden = activity;
  $("activity-panel").hidden = !activity;
  $("show-staff").setAttribute("aria-pressed", String(!activity));
  $("show-activity").setAttribute("aria-pressed", String(activity));
  if (activity && !$("account-form").hidden) closeAccountForm();
}
async function loadSummary() {
  const turn = ++summaryTurn;
  try {
    const s = await api("accounts/activity");
    if (turn !== summaryTurn) return;
    $("admin-message").textContent = "";
    $("account-total").textContent = formatCount(s.accounts);
    $("blocked-total").textContent = formatCount(s.blocked);
    $("entry-total").textContent = formatCount(s.entries);
    $("export-total").textContent = formatCount(s.exports);
    const select = $("event-operation"), selected = select.value;
    select.replaceChildren(new Option("Все действия",""), ...Object.entries(s.operations).map(([key,label])=>new Option(label,key)));
    select.value = selected;
  } catch (error) { if (turn === summaryTurn) report(error,"admin-message","Сводка недоступна. Нажмите «Обновить»."); }
}
function activityItem(item) {
  const row = element("div",undefined,"event-row");
  const who = element("div");
  who.append(element("strong",item.actor),element("small",item.channel));
  const what = element("div");
  const info = [item.target && "Сотрудник · " + item.target, item.recordId && "Запись № " + item.recordId, item.description];
  what.append(element("strong",item.label),element("small",info.filter(Boolean).join(" · ")));
  row.append(element("time",clock.format(new Date(item.time))), who, what,
    element("span",item.amount == null ? "" : formatCount(item.amount) + (item.label === "Изменена численность" ? " чел." : " строк")));
  return row;
}
async function loadEvents(number) {
  const turn = ++eventTurn;
  const input = {login:$("event-login").value.trim(), operation:$("event-operation").value || null,
    from:$("event-from").value || null,through:$("event-through").value || null,page:number};
  $("event-message").textContent = "Загружаем события…";
  $("events").replaceChildren();
  $("event-count").textContent = "";
  $("event-pager").hidden = true;
  if (input.from && input.through && input.from > input.through) {
    $("event-message").textContent = "Укажите даты в правильном порядке.";
    return;
  }
  try {
    delete $("activity-filter").dataset.unapplied;
    const result = await api("accounts/activity/search","POST",input);
    if (turn !== eventTurn) return;
    armIdle();
    eventPage = number;
    $("events").replaceChildren(...result.rows.map(activityItem));
    $("event-message").textContent = result.total ? "" : "За этот период подходящих действий нет.";
    $("event-count").textContent = formatCount(result.total);
    $("event-page").textContent = (number + 1) + " из " + result.pages;
    $("event-pager").hidden = result.pages <= 1;
    $("event-prev").disabled = number === 0;
    $("event-next").disabled = number + 1 >= result.pages;
  } catch (error) { if (turn === eventTurn) report(error,"event-message","Не удалось загрузить журнал действий."); }
}
function activities(login="",operation="") {
  switchPanel(true);
  void loadSummary();
  $("event-login").value = login;
  $("event-operation").value = operation;
  $("event-from").value = $("event-through").value = operation ? minskDay() : "";
  void loadEvents(0);
  $("activity-panel").scrollIntoView({block:"nearest"});
}
$("all-staff").onclick = () => { switchPanel(false); $("staff-filter").reset(); };
$("blocked-staff").onclick = () => {
  switchPanel(false);
  setMobileFilter(null);
  $("staff-search").value = $("role-filter").value = "";
  $("block-filter").value = "true";
  void staffList(0);
};
$("today-entry").onclick = () => activities("","ENTRY");
$("today-export").onclick = () => activities("","EXPORT");
$("show-staff").onclick = () => { switchPanel(false); void staffList(0); };
$("show-activity").onclick = () => activities();
$("admin-refresh").onclick = () => {
  void loadSummary();
  if ($("activity-panel").hidden) void staffList(staffPage); else void loadEvents(eventPage);
};
$("activity-filter").onsubmit = e => { e.preventDefault(); void loadEvents(0); };
$("event-prev").onclick = () => void loadEvents(eventPage - 1);
$("event-next").onclick = () => void loadEvents(eventPage + 1);
$("staff-filter").onsubmit = e => { e.preventDefault(); void staffList(0); };
for (const id of ["role-filter","block-filter"]) $(id).onchange = () => {
  if ($("role-filter").value === "ADMIN" || $("block-filter").value !== "false") setMobileFilter(null);
  void staffList(0);
};
for (const id of ["staff-filter","activity-filter"]) $(id).addEventListener("reset", () => {
  if (id === "staff-filter") setMobileFilter(null);
  const version = generation;
  // При нажатии «Сбросить» браузер возвращает исходные значения после события reset.
  setTimeout(() => {
    if (version === generation && viewerRole === "ADMIN") {
      if (id === "staff-filter") void staffList(0); else void loadEvents(0);
    }
  }, 0);
});

function openEditor(user) {
  switchPanel(false);
  editing = user;
  $("account-form").reset();
  $("staff-message").textContent = "";
  $("editor-title").textContent = user ? "Права сотрудника" : "Новая учётная запись";
  $("account-form").hidden = false;
  $("new-account").disabled = true;
  $("staff-name").readOnly = $("staff-login").readOnly = Boolean(user);
  $("staff-password").disabled = $("staff-password").parentElement.hidden = Boolean(user);
  $("account-form").querySelector("button[type=submit]").textContent = user ? "Сохранить права" : "Создать";
  if (user) {
    for (const [field,key] of Object.entries({name:"fullName",login:"login",role:"role",unit:"unit",region:"region",district:"district"}))
      $("staff-" + field).value = user[key] || "";
    $("staff-entry").checked = user.entryEnabled;
    $("staff-export").checked = user.exportEnabled;
  }
  suggestDistricts();
  staffFields();
  if (user?.council) $("staff-council").value = user.council;
  $("account-form").scrollIntoView({block:"start"});
  $(user ? "staff-role" : "staff-name").focus({preventScroll:true});
}

function staffFields() {
  const role = $("staff-role").value;
  for (const [field, active] of [
    ["staff-region", role !== "MINISTRY"],
    ["staff-district", role === "DISTRICT_HEAD" || role === "OFFICER"]
  ]) {
    $(field).disabled = !active;
    $(field).parentElement.hidden = !active;
  }
  suggestCouncils();
  $("entry-control").hidden = role !== "OFFICER";
  $("export-control").hidden = role === "OFFICER";
  $("staff-hint").textContent = {
    OFFICER:"Создание и просмотр собственных записей. Изменение численности своего участка. Область и район определяют, кто видит эти карточки.",
    DISTRICT_HEAD:"Просмотр всех карточек указанного района в выбранной области.",
    REGION:"Просмотр всех карточек указанной области.",
    MINISTRY:"Просмотр карточек участковых во всех подразделениях страны."
  }[role];
}
function closeAccountForm() {
  editing = null;
  $("account-form").reset();
  suggestDistricts();
  $("account-form").hidden = true;
  $("new-account").disabled = false;
}
$("new-account").addEventListener("click", () => openEditor(null));
$("cancel-account").addEventListener("click", closeAccountForm);
$("staff-role").addEventListener("change", () => {
  $("staff-export").checked = false;
  $("staff-entry").checked = true;
  staffFields();
});
$("account-form").addEventListener("submit", async event => {
  event.preventDefault();
  const version = generation;
  const assignment = {login:$("staff-login").value.trim(),fullName:$("staff-name").value.trim(),
    role:$("staff-role").value,unit:$("staff-unit").value.trim(),
    region:$("staff-region").disabled ? null : $("staff-region").value.trim(),
    district:$("staff-district").disabled ? null : $("staff-district").value.trim(),
    council:$("staff-council").disabled ? null : $("staff-council").value || null};
  const button = $("account-form").querySelector("button[type=submit]");
  const target = editing;
  const entryEnabled = assignment.role === "OFFICER" && $("staff-entry").checked;
  const exportEnabled = assignment.role !== "OFFICER" && $("staff-export").checked;
  const rights = assignment.role === "OFFICER" ? (entryEnabled ? "Ввод разрешён" : "Ввод запрещён") :
    (exportEnabled ? "Разрешена выгрузка полных карточек в Excel" : "Экспорт запрещён");
  const prompt = target ? "Изменить права " + target.login + "? Сеансы сотрудника завершатся." : "Создать учётную запись " + assignment.login + "?";
  if (button.disabled || !confirm(prompt + "\n" + $("staff-hint").textContent + "\n" + rights + "\n" +
    [assignment.unit,assignment.region,assignment.district,assignment.council].filter(Boolean).join(" · ") +
    (target?.role === "OFFICER" ? "\nИзменение территории повлияет на доступ ко всем записям участка." : ""))) return;
  button.disabled = true;
  const password = $("staff-password").value;
  $("staff-password").value = "";
  try {
    const fields = {assignment,entryEnabled,exportEnabled};
    if (target) await api("accounts/" + target.id + "/access","PUT",{...fields,version:target.version});
    else await api("accounts", "POST", {...fields,password});
    if (version !== generation) return;
    closeAccountForm();
    void loadSummary();
    await staffList(target ? staffPage : 0, target ? "Права сохранены. Сотруднику нужно войти заново." : "Учётная запись создана.");
  } catch (error) {
    if (version === generation) report(error, "staff-message", error.status === 409 ?
      (target ? "Права уже изменены. Обновите список." : "Такой логин уже занят.") : error.status === 422 ?
      "У участкового есть записи. Перед сменой роли нужно решить вопрос передачи участка." :
      "Не удалось сохранить данные. Проверьте поля и подключение.");
  } finally { button.disabled = false; }
});
function phoneBadge(mobile) {
  const phones = mobile.phones;
  const state = mobile.status;
  const label = {CURRENT:"Актуальная", OUTDATED:"Нужно обновить", UNKNOWN:"Нет свежих данных"};
  if (!phones.length) return element("span","Android · нет данных","phone-empty");
  const details = element("details",undefined,"phone-list");
  const versions = [...new Set(phones.map(p => p.name))];
  const title = element("summary");
  title.append(element("b","Android " + versions.join(", ")), element("span",label[state],"phone-state"));
  details.dataset.status = state;
  details.append(title);
  for (const item of phones) {
    const row = element("div",undefined,"phone-info");
    row.dataset.status = item.status;
    const date = new Date(item.reportedAt).toLocaleString("ru-RU", {
      timeZone:"Europe/Minsk", day:"2-digit", month:"2-digit", year:"numeric", hour:"2-digit", minute:"2-digit"
    });
    row.append(element("b",item.model),element("span","Версия " + item.name + " · сборка " + item.code),
      element("span",label[item.status],"phone-state"),element("span",date + " · Минск"));
    details.append(row);
  }
  return details;
}
function staffRow(user) {
  const row = element("div",undefined,"staff-row");
  const name = element("div");
  name.append(element("strong",user.fullName),element("span",user.login));
  const unit = element("div",user.unit || "Подразделение не задано");
  unit.append(element("span",[user.region,user.district].filter(Boolean).join(" · ")));
  if (user.role === "OFFICER") {
    councilPicker(user,unit);
    const records = element("button","Записи участка","quiet manage-records");
    records.type = "button";
    records.addEventListener("click",()=>openManagement(user));
    name.append(records);
  }
  const role = element("div",user.roleLabel);
  role.append(element("span",user.blocked ? "Заблокирован" : "Активен", user.blocked ? "blocked" : ""));
  if (user.role !== "ADMIN") {
    const permission = user.role === "OFFICER" ? (user.entryEnabled ? "Ввод разрешён" : "Ввод запрещён") :
      (user.exportEnabled ? "Excel разрешён" : "Excel запрещён");
    role.append(element("span",permission,"access-note"));
  }
  const tools = element("div",undefined,"staff-tools");
  if (user.mobile) role.append(phoneBadge(user.mobile));
  const history = element("button","Действия","quiet");
  history.type = "button";
  history.onclick = () => activities(user.login);
  row.append(name,role,unit,tools);
  tools.append(history);
  if (user.role !== "ADMIN") {
    const action = element("button",user.blocked ? "Разблокировать" : "Заблокировать","quiet");
    action.type = "button";
    action.addEventListener("click",async () => {
      if (!confirm(action.textContent + " доступ для " + user.login + "?")) return;
      const version = generation;
      action.disabled = true;
      try {
        await api("accounts/" + encodeURIComponent(user.id) + "/block","PUT",{blocked:!user.blocked});
        if (version === generation) { void loadSummary(); await staffList(staffPage, "Доступ изменён."); }
      } catch (error) {
        if (version === generation) report(error, "staff-message","Не удалось изменить доступ.");
      } finally { action.disabled = false; }
    });
    const edit = element("button","Права","secondary");
    edit.type = "button";
    edit.onclick = () => openEditor(user);
    tools.prepend(edit);
    tools.append(action);
  }
  return row;
}
async function staffList(number, message = "") {
  delete $("staff-filter").dataset.unapplied;
  const turn = ++staffTurn;
  $("staff-message").textContent = "Загружаем сотрудников…";
  try {
    const blocked = $("block-filter").value;
    const result = await api("accounts/search","POST", {page:number, query:$("staff-search").value.trim(),
      role:$("role-filter").value || null, blocked:blocked === "" ? null : blocked === "true", mobile:mobileFilter});
    if (turn !== staffTurn) return;
    armIdle();
    if (number > 0 && number >= result.pages) return staffList(Math.max(0,result.pages - 1), message);
    staffPage = number;
    showMobileSummary(result.mobile);
    $("staff-message").textContent = message || (result.total ? "" : "Подходящих сотрудников нет.");
    $("staff-count").textContent = "Всего: " + result.total;
    $("staff-list").replaceChildren(...result.accounts.map(staffRow));
    $("staff-page").textContent = (number + 1) + " из " + result.pages;
    $("staff-pager").hidden = result.pages <= 1;
    $("staff-prev").disabled = number === 0;
    $("staff-next").disabled = number + 1 >= result.pages;
  } catch (error) {
    if (turn === staffTurn) {
      $("staff-list").replaceChildren();
      $("staff-count").textContent = "";
      $("staff-pager").hidden = true;
      report(error,"staff-message","Не удалось загрузить список сотрудников.");
    }
  }
}
$("staff-prev").addEventListener("click",()=>void staffList(staffPage - 1));
$("staff-next").addEventListener("click",()=>void staffList(staffPage + 1));

function resetOverview() {
  overviewTurn++;
  overview = null;
  $("staff-welcome").textContent = $("overview-note").textContent = "";
  $("known-regions").replaceChildren();
  $("known-districts").replaceChildren();
  territoryNames = {};
  councilNames = {};
  viewerRole = "";
  $("staff-council").replaceChildren();
  $("percent").textContent = "—";
  $("scope-name").textContent = "";
  $("coverage-description").textContent = "Загрузка сводки…";
  $("progress").value = 0;
  $("area-search").value = "";
  $("area-list").replaceChildren();
  $("territories").hidden = $("expand-label").hidden = true;
  $("overview-toggle").disabled = true;
  $("overview-toggle").setAttribute("aria-expanded", "false");
  metrics.forEach(button => { button.querySelector("strong").textContent = "—"; });
  setCategory("ALL");
}

function setCategory(key) {
  selectedCategory = key;
  for (const button of metrics) {
    const active = button.dataset.category === key;
    button.setAttribute("aria-pressed", String(active));
    if (active) $("category-heading").textContent = button.querySelector(".metric-label").textContent;
  }
  const categories = {
    RESIDENTS:["RESIDENTIAL"], NOT_ABANDONED:["RESIDENTIAL","VACANT"],
    REGISTERED:["RESIDENTIAL"], RESIDENTIAL:["RESIDENTIAL"], ABANDONED:["ABANDONED"]
  };
  const allowed = categories[key];
  const status = $("status");
  for (const option of status.options) {
    option.disabled = option.hidden = Boolean(allowed && option.value && !allowed.includes(option.value));
  }
  status.value = allowed?.length === 1 ? allowed[0] : "";
  status.disabled = allowed?.length === 1;
  status.options[0].textContent = key === "NOT_ABANDONED" ? "Жилые и пустующие" : "Все помещения";
  categoryHint();
}

function categoryHint() {
  $("category-help").textContent = {
    RESIDENTS:"Последняя карточка каждого жителя", REGISTERED:"Жилые помещения на учёте",
    NOT_ABANDONED:overview ? "В том числе пустующих " + formatCount(overview.vacant) : "Жилые и пустующие",
    OWNERS:"По отметке о владении оружием в карточке",
    RESIDENTIAL:"По последней записи на каждый адрес",
    ABANDONED:"По последней записи на каждый адрес"
  }[selectedCategory] || "";
}

for (const button of metrics) {
  button.addEventListener("click", () => {
    $("filters").reset();
    setRangeVisibility(false);
    setCategory(button.dataset.category);
    applyFilters();
    if ($("filters").getBoundingClientRect().bottom > window.innerHeight) {
      $("ledger").scrollIntoView({block:"start"});
    }
  });
}

function percentage(area) {
  return area.percent == null ? "—" : formatCount(area.percent) + "%";
}

function coverageText(area) {
  if (!area.officers) return "Нет назначенных участковых";
  if (!area.assigned) return "Учтено " + formatCount(area.residents) + " · Численность не указана";
  return "Учтено " + formatCount(area.covered) + " из " + formatCount(area.assigned) + " жителей";
}

function areaRow(area, expandable) {
  const row = element(expandable ? "summary" : "div", undefined, "area-row");
  const name = element("span", area.name, "area-name");
  const info = element("span", coverageText(area), "area-info");
  if (area.assigned && area.missing) info.append(" · Без плана " + area.missing);
  const bar = element("progress");
  bar.max = 100;
  bar.value = area.percent ?? 0;
  bar.setAttribute("aria-hidden", "true");
  row.append(name, info, bar, element("strong", percentage(area)));
  return row;
}

function renderTerritories() {
  if (!overview) return;
  const term = normalizeArea($("area-search").value);
  const opened = new Set(Array.from($("area-list").querySelectorAll("details[open]"), node=>node.dataset.name));

  function branch(area, parent, filter) {
    const key = parent + "/" + area.name;
    const matches = !filter || normalizeArea(area.name).includes(term);
    if (!area.children.length) return matches ? areaRow(area, false) : null;
    const children = matches ? null : area.children.map(child=>branch(child,key,true)).filter(Boolean);
    if (children && !children.length) return null;
    const group = element("details");
    group.dataset.name = key;
    group.append(areaRow(area,true));
    // Создаём строки сельсоветов только при раскрытии района или поиске.
    function showChildren() {
      if (group.childElementCount === 1) {
        group.append(...(children || area.children.map(child=>branch(child,key,false))));
      }
    }
    group.open = Boolean(term && filter) || (!term && opened.has(key));
    if (group.open) showChildren();
    else group.addEventListener("toggle", showChildren, {once:true});
    return group;
  }
  $("area-list").replaceChildren(...overview.coverage.children.map(area=>branch(area,"",true)).filter(Boolean));
  $("area-empty").hidden = Boolean($("area-list").childElementCount);
}

$("overview-toggle").addEventListener("click", () => {
  const open = $("territories").hidden;
  $("territories").hidden = !open;
  $("overview-toggle").setAttribute("aria-expanded", String(open));
});
$("area-search").addEventListener("input", renderTerritories);

async function loadOverview() {
  const turn = ++overviewTurn;
  try {
    const result = await api("overview");
    if (turn !== overviewTurn) return;
    overview = result;
    const area = result.coverage;
    $("percent").textContent = percentage(area);
    $("scope-name").textContent = area.name;
    $("coverage-description").textContent = coverageText(area);
    $("progress").value = area.percent ?? 0;
    const hasAreas = area.children.length > 0;
    $("overview-toggle").disabled = !hasAreas;
    $("expand-label").hidden = !hasAreas;
    const label = viewerRole === "MINISTRY" ? "Области и Минск" : viewerRole === "REGION" ? "Районы" : "Сельсоветы";
    $("expand-label").textContent = $("area-heading").textContent = label;
    if (hasAreas) renderTerritories();
    else $("territories").hidden = true;
    const notes = [];
    if (area.missing && area.assigned) {
      notes.push("Участков без указанной численности — " + area.missing +
        ". Учтённые на них жители (" + formatCount(area.residents - area.covered) + ") не входят в процент.");
    } else if (area.missing) {
      notes.push("Для расчёта процента укажите численность жителей в профиле участкового на телефоне.");
    }
    if (area.covered > area.assigned) notes.push("Учтено больше жителей, чем указано в профилях. Проверьте численность.");
    $("overview-note").textContent = notes.join(" ");
    for (const button of metrics) {
      button.querySelector("strong").textContent = formatCount(result.counts[button.dataset.category]);
    }
    categoryHint();
  } catch (error) {
    if (turn !== overviewTurn) return;
    if (!overview) $("coverage-description").textContent = "Нет данных";
    report(error, "overview-note", "Сводку не удалось обновить. Повторите попытку.");
  }
}

async function loadTerritories() {
  const version = generation;
  try {
    const data = await api("accounts/territories");
    if (version !== generation) return;
    territoryNames = data.regions;
    councilNames = data.councils;
    $("known-regions").replaceChildren(...Object.keys(territoryNames).map(name=>element("option",name)));
    suggestDistricts();
  } catch (error) {
    if (version === generation) report(error, "staff-message","Справочник территорий недоступен. Названия можно ввести вручную.");
  }
}
function suggestDistricts() {
  suggestCouncils();
  const names = territoryNames[$("staff-region").value.trim()];
  $("known-districts").replaceChildren(...(Array.isArray(names) ? names : []).map(name=>element("option",name)));
}
$("staff-region").addEventListener("input",suggestDistricts);

function normalizeArea(name) {
  return (name || "").trim().toLowerCase().replaceAll("ё", "е");
}

function councilsFor(region, district) {
  const area = Object.keys(territoryNames).find(r=>normalizeArea(r) === normalizeArea(region));
  if (!area || area === "г. Минск") return [];
  const key = name => normalizeArea(name).replace(/ район$/, "");
  const local = territoryNames[area].find(d=>key(d) === key(district));
  return local ? councilNames[local] || [] : [];
}

function fillCouncils(select, names, current = "") {
  select.replaceChildren(new Option("Без привязки к сельсовету",""), ...names.map(n=>new Option(n,n)));
  select.value = current;
}

function suggestCouncils() {
  const select = $("staff-council");
  const names = councilsFor($("staff-region").value, $("staff-district").value);
  select.parentElement.hidden = select.disabled = $("staff-role").value !== "OFFICER" || !names.length;
  fillCouncils(select,names);
}

function councilPicker(user, unit) {
  const names = councilsFor(user.region, user.district);
  if (!names.length) {
    if (user.council) unit.append(element("span",user.council));
    return;
  }
  const picker = element("div",undefined,"council-picker");
  const select = element("select");
  select.setAttribute("aria-label","Сельсовет участка · " + user.fullName);
  fillCouncils(select,names,user.council || "");
  const save = element("button","Сохранить сельсовет","secondary");
  save.type = "button";
  save.hidden = true;
  select.addEventListener("change",()=>{ save.hidden = select.value === (user.council || ""); });
  save.addEventListener("click",async ()=>{
    const version = generation;
    if (!confirm("Изменить привязку участка " + user.login + "?\n" + select.selectedOptions[0].textContent +
        "\nВся статистика этого участкового будет пересчитана.")) return;
    save.disabled = select.disabled = true;
    try {
      await api("accounts/" + encodeURIComponent(user.id) + "/council","PUT",{council:select.value});
      if (version === generation) await staffList(staffPage, "Привязка участка сохранена.");
    } catch (error) {
      if (version === generation) report(error, "staff-message","Не удалось сохранить сельсовет.");
    } finally { save.disabled = select.disabled = false; }
  });
  picker.append(select,save);
  unit.append(picker);
}
$("staff-district").addEventListener("input",suggestCouncils);

function closeManagement() {
  managementTurn++;
  managementOwner = null;
  managementQuery = "";
  $("management-list").replaceChildren();
  $("management-title").textContent = $("management-status").textContent = $("management-query").value = "";
  $("management-pager").hidden = true;
  if ($("management").open) $("management").close();
}

function openManagement(owner) {
  managementOwner = owner;
  managementQuery = "";
  $("management-title").textContent = owner ? "Записи · " + owner.fullName : "Численность жителей";
  $("management-hint").textContent = owner
    ? "Действия относятся к одной записи. Очистка сведений сохраняет помещение, его статус и дату обхода."
    : "Укажите количество жителей на участке. Значение 0 означает, что численность не задана.";
  $("management-query").placeholder = owner ? "ФИО гражданина или адрес" : "ФИО участкового или территория";
  $("management").showModal();
  $("management-query").focus();
  void loadManagement(0);
}

function managementLabel(title, detail) {
  const box = element("div");
  box.append(element("strong",title),element("div",detail,"management-info"));
  return box;
}

function populationEntry(section, turn) {
  const row = element("div",undefined,"management-entry");
  const form = element("form",undefined,"plan-editor");
  const input = element("input");
  input.type = "number";
  input.min = "0"; input.max = "1000000"; input.required = true;
  input.value = String(section.total);
  input.setAttribute("aria-label","Численность · " + section.name);
  const save = element("button","Сохранить","secondary");
  save.type = "submit";
  save.disabled = true;
  input.addEventListener("input",()=>{ save.disabled = !input.validity.valid || input.valueAsNumber === section.total; });
  form.addEventListener("submit",async event=>{
    event.preventDefault();
    if (save.disabled || turn !== managementTurn) return;
    const total = input.valueAsNumber;
    if (!confirm("Изменить численность участка?\n" + section.name + "\n" + section.area + "\n" + section.total + " → " + total)) return;
    input.disabled = save.disabled = true;
    const version = generation;
    try {
      await api("population/" + encodeURIComponent(section.id),"PUT",{total,expected:section.total});
      if (version === generation) void loadOverview();
      if (turn !== managementTurn) return;
      section.total = total;
      $("management-status").textContent = "Сохранено · " + section.name + " · " + formatCount(total);
    } catch (error) {
      if (turn !== managementTurn) return;
      if (error.status === 409) {
        await loadManagement(managementPage,"Численность уже изменена. Проверьте новое значение.");
      } else {
        save.disabled = false;
        report(error,"management-status","Не удалось сохранить численность.");
      }
    } finally { input.disabled = false; }
  });
  form.append(input, save);
  row.append(managementLabel(section.name,section.area || "Мой участок"),form);
  return row;
}

function removalEntry(record, turn) {
  const row = element("div",undefined,"management-entry");
  const identity = record.fullName || labels[record.status] + " помещение";
  const detail = ["№ " + record.id,record.address,record.date].filter(Boolean).join(" · ");
  row.append(managementLabel(identity,detail));
  const buttons = element("div",undefined,"management-actions");
  for (const citizen of [true,false]) {
    const button = element("button",citizen ? "Очистить сведения о гражданине" : "Удалить запись",
      citizen ? "quiet" : "quiet danger");
    button.type = "button";
    button.addEventListener("click",async ()=>{
      if (turn !== managementTurn || !managementOwner) return;
      const warning = citizen ? "Будут удалены ФИО, контакты, данные о жителях, отметка о владельце оружия и примечания. Помещение останется."
        : "Вся запись вместе со сведениями о гражданине будет удалена.";
      if (!confirm(button.textContent + "?\n" + identity + "\n" + detail + "\n" + warning + "\nОтменить действие нельзя.")) return;
      const path = "accounts/" + encodeURIComponent(managementOwner.id) + "/records/" + encodeURIComponent(record.id);
      for (const control of buttons.children) control.disabled = true;
      try {
        await api(path + (citizen ? "/citizen" : ""),"DELETE");
        if (turn === managementTurn) await loadManagement(managementPage,citizen ? "Сведения о гражданине очищены." : "Запись удалена.");
      } catch (error) {
        if (turn === managementTurn) report(error,"management-status","Не удалось выполнить действие. Обновите список.");
        for (const control of buttons.children) control.disabled = false;
      }
    });
    buttons.append(button);
  }
  row.append(buttons);
  return row;
}

async function loadManagement(page, message) {
  const turn = ++managementTurn;
  const owner = managementOwner;
  const path = owner ? "accounts/" + encodeURIComponent(owner.id) + "/records/search" : "population/search";
  $("management-list").replaceChildren();
  $("management-status").textContent = "Загружаем…";
  $("management-pager").hidden = true;
  try {
    const result = await api(path,"POST",{query:managementQuery,page});
    if (turn !== managementTurn) return;
    if (page && page >= result.pages) return loadManagement(Math.max(0,result.pages - 1),message);
    managementPage = page;
    const rows = owner ? result.records.map(record=>removalEntry(record,turn)) : result.sections.map(section=>populationEntry(section,turn));
    $("management-list").replaceChildren(...rows);
    $("management-status").textContent = message || (result.total ? "Найдено " + formatCount(result.total) : "Ничего не найдено");
    $("management-pager").hidden = result.pages <= 1;
    $("management-page").textContent = (page + 1) + " из " + result.pages;
    $("management-prev").disabled = page === 0;
    $("management-next").disabled = page + 1 >= result.pages;
  } catch (error) {
    if (turn === managementTurn) report(error,"management-status","Не удалось загрузить список.");
  }
}

$("manage-plans").addEventListener("click",()=>openManagement(null));
$("management-close").addEventListener("click",closeManagement);
$("management").addEventListener("cancel",event=>{ event.preventDefault(); closeManagement(); });
$("management-filter").addEventListener("submit",event=>{
  event.preventDefault();
  managementQuery = $("management-query").value.trim();
  void loadManagement(0);
});
$("management-prev").addEventListener("click",()=>void loadManagement(managementPage - 1));
$("management-next").addEventListener("click",()=>void loadManagement(managementPage + 1));

