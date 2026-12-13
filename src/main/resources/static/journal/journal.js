"use strict";

const $ = id => document.getElementById(id);
const labels = { RESIDENTIAL: "Жилое", VACANT: "Пустующее", ABANDONED: "Заброшенное" };
const channel = typeof BroadcastChannel === "function" ? new BroadcastChannel("journal-session") : null;
const defaultFilters = {query:"", status:null, order:"NEWEST", from:null, through:null};
let staffPage = 0, staffTurn = 0;
let generation = 0, page = 0, pages = 0, filters = defaultFilters;
let listRequest = 0, cardRequest = 0, idleTimer;
let requests = new AbortController();
const logoutFlag = "journal-logout-pending";

function reset() {
  generation++;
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
async function api(path, method = "GET", data) {
  const response = await fetch("/web/" + path, {
    method, credentials: "same-origin", mode: "same-origin", cache: "no-store", redirect: "error",
    signal: requests.signal,
    headers: data === undefined ? {"X-Journal-Request":"1"} : {"X-Journal-Request":"1", "Content-Type":"application/json"},
    body: data === undefined ? undefined : JSON.stringify(data)
  });
  if (!response.ok) throw Object.assign(new Error(), { status: response.status });
  return response.status === 204 ? null : response.json();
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
  const admin = person.role === "ADMIN";
  $("staff").hidden = !admin;
  $("journal").hidden = admin;
  $("employee").textContent = person.fullName;
  if (admin) {
    $("staff-title").focus({preventScroll:true});
    armIdle();
    void staffList(0);
    return;
  }
  if (person.role && person.role !== "OFFICER") {
    $("journal-title").textContent = "Журнал подразделений";
    $("department").textContent = person.scope + " · Только просмотр";
  } else {
    $("department").textContent = person.department;
  }
  $("journal-title").focus({preventScroll:true});
  armIdle();
  void loadPage(0);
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
  const input = {login: $("login").value.trim(), password: $("password").value};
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
    $("login-message").textContent = error.status === 401 ? "Неверный логин или пароль." : "Не удалось связаться с сервером. Повторите вход.";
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
async function loadPage(number) {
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
    const received = new Date();
    $("received-at").dateTime = received.toISOString();
    $("received-at").textContent = received.toLocaleString("ru-RU", {day:"2-digit",month:"2-digit",hour:"2-digit",minute:"2-digit",second:"2-digit"});
    $("freshness").hidden = false;
    $("rows").replaceChildren(...result.records.map(listRow));
    $("count").textContent = "Всего: " + result.total;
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
  const next = {query:$("query").value.trim(), status:$("status").value || null, order:$("order").value, from:null, through:null};
  if (period === "today" || period === "week") {
    next.from = calendarDate(first); next.through = calendarDate(today);
  } else if (period === "custom") {
    next.from = $("date-from").value; next.through = $("date-through").value;
  }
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
$("refresh").addEventListener("click", () => applyFilters(true));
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

function staffFields() {
  const role = $("staff-role").value;
  for (const [field, active] of [
    ["staff-region", role !== "MINISTRY"],
    ["staff-district", role === "DISTRICT_HEAD" || role === "OFFICER"]
  ]) {
    $(field).disabled = !active;
    $(field).parentElement.hidden = !active;
  }
  $("staff-hint").textContent = {
    OFFICER:"Создание и удаление собственных записей. Область и район определяют, кто видит эти карточки.",
    DISTRICT_HEAD:"Просмотр всех карточек указанного района в выбранной области.",
    REGION:"Просмотр всех карточек указанной области.",
    MINISTRY:"Просмотр карточек участковых во всех подразделениях страны."
  }[role];
}
function closeAccountForm() {
  $("account-form").reset();
  $("account-form").hidden = true;
  $("new-account").disabled = false;
}
$("new-account").addEventListener("click", () => {
  $("staff-message").textContent = "";
  $("account-form").hidden = false;
  $("new-account").disabled = true;
  staffFields();
  $("staff-name").focus();
});
$("cancel-account").addEventListener("click", closeAccountForm);
$("staff-role").addEventListener("change", staffFields);
$("account-form").addEventListener("submit", async event => {
  event.preventDefault();
  const version = generation;
  const assignment = {login:$("staff-login").value.trim(),fullName:$("staff-name").value.trim(),
    role:$("staff-role").value,unit:$("staff-unit").value.trim(),
    region:$("staff-region").disabled ? null : $("staff-region").value.trim(),
    district:$("staff-district").disabled ? null : $("staff-district").value.trim()};
  const button = $("account-form").querySelector("button[type=submit]");
  if (button.disabled || !confirm("Создать учётную запись " + assignment.login + "?\n" + $("staff-hint").textContent +
    "\n" + [assignment.unit,assignment.region,assignment.district].filter(Boolean).join(" · "))) return;
  button.disabled = true;
  const password = $("staff-password").value;
  $("staff-password").value = "";
  try {
    await api("accounts", "POST", {assignment,password});
    if (version !== generation) return;
    closeAccountForm();
    await staffList(0,"Учётная запись создана.");
  } catch (error) {
    if (version === generation) report(error, "staff-message", error.status === 409 ?
      "Такой логин уже занят." : "Не удалось создать запись. Проверьте поля и подключение.");
  } finally { button.disabled = false; }
});
function staffRow(user) {
  const row = element("div",undefined,"staff-row");
  const name = element("div");
  name.append(element("strong",user.fullName),element("span",user.login));
  const unit = element("div",user.unit || "Подразделение не задано");
  unit.append(element("span",[user.region,user.district].filter(Boolean).join(" · ")));
  const role = element("div",user.roleLabel);
  role.append(element("span",user.blocked ? "Заблокирован" : "Активен", user.blocked ? "blocked" : ""));
  row.append(name,role,unit);
  if (user.role !== "ADMIN") {
    const action = element("button",user.blocked ? "Разблокировать" : "Заблокировать","quiet");
    action.type = "button";
    action.addEventListener("click",async () => {
      if (!confirm(action.textContent + " доступ для " + user.login + "?")) return;
      const version = generation;
      action.disabled = true;
      try {
        await api("accounts/" + encodeURIComponent(user.id) + "/block","PUT",{blocked:!user.blocked});
        if (version === generation) await staffList(staffPage, "Доступ изменён.");
      } catch (error) {
        if (version === generation) report(error, "staff-message","Не удалось изменить доступ.");
      } finally { action.disabled = false; }
    });
    row.append(action);
  }
  return row;
}
async function staffList(number, message = "") {
  const turn = ++staffTurn;
  $("staff-message").textContent = "Загружаем сотрудников…";
  try {
    const result = await api("accounts?page=" + number);
    if (turn !== staffTurn) return;
    armIdle();
    staffPage = number;
    $("staff-message").textContent = message;
    $("staff-count").textContent = "Всего: " + result.total;
    $("staff-list").replaceChildren(...result.accounts.map(staffRow));
    $("staff-page").textContent = (number + 1) + " из " + result.pages;
    $("staff-pager").hidden = result.pages <= 1;
    $("staff-prev").disabled = number === 0;
    $("staff-next").disabled = number + 1 >= result.pages;
  } catch (error) {
    if (turn === staffTurn) report(error,"staff-message","Не удалось загрузить список сотрудников.");
  }
}
$("staff-prev").addEventListener("click",()=>void staffList(staffPage - 1));
$("staff-next").addEventListener("click",()=>void staffList(staffPage + 1));
