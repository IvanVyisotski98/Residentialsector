"use strict";

let securityStatus, securityTimer, securityTurn = 0, securityTab = "", noticePage = 0, reviewed = false;
let fileResponse, confirming = false;

function wipeFactor() {
  $("factor-begin").reset();
  $("factor-finish").reset();
  $("factor-key").textContent = "";
  $("factor-qr").width = 1;
  $("backup-codes").replaceChildren();
  $("backup-panel").hidden = $("factor-finish").hidden = true;
  $("factor-begin").hidden = false;
}
function resetSecurity() {
  clearInterval(securityTimer);
  securityTurn++;
  securityStatus = null;
  securityTab = "";
  confirming = false;
  if ($("security").open) $("security").close();
  if ($("file-dialog").open) $("file-dialog").close();
  resolveFile(null);
  wipeFactor();
  $("device-query").value = "";
  $("device-rows").replaceChildren();
  $("notice-rows").replaceChildren();
  $("notice-count").textContent = "…";
  $("security-message").textContent = "";
}
async function refreshSecurity() {
  const gen = generation;
  try {
    const status = await api("security");
    if (gen !== generation) return;
    securityStatus = status;
    $("go-factor").hidden = !status.eligible;
    $("notice-count").textContent = String(status.unread);
    $("notice-count").classList.toggle("unread",status.unread > 0);
    return status;
  } catch (error) {
    if (gen === generation) {
      $("notice-count").textContent = "—";
      report(error, "security-message", "Статус недоступен. Повторите попытку.");
    }
  }
}
function startSecurity() {
  $("go-notices").hidden = $("device-filter").hidden = viewerRole !== "ADMIN";
  $("go-factor").hidden = viewerRole === "OFFICER";
  void refreshSecurity();
  if (viewerRole === "ADMIN") securityTimer = setInterval(() => {
    if (!document.hidden) void refreshSecurity();
  }, 60000);
}
function canLeaveSecurity() {
  return !confirming && ($("backup-panel").hidden || confirm("Вы сохранили резервные коды? Повторно показать их будет невозможно."));
}
function closeSecurity() {
  if (!canLeaveSecurity()) return;
  securityTurn++;
  if (!$("factor-finish").hidden) void api("security/setup","DELETE").catch(()=>{});
  wipeFactor();
  $("device-rows").replaceChildren();
  $("notice-rows").replaceChildren();
  $("device-query").value = "";
  $("security").close();
}
$("security").addEventListener("cancel", e => { e.preventDefault(); closeSecurity(); });
$("security-close").onclick = closeSecurity;
$("backup-done").onclick = () => { $("backup-panel").hidden = true; closeSecurity(); };
$("security-open").onclick = () => void openSecurity(securityStatus?.eligible || viewerRole !== "OFFICER" ? "factor" : "device");
$("security-alerts").onclick = () => void openSecurity("notice");
$("security-devices").onclick = () => void openSecurity("device");
$("go-factor").onclick = () => void openSecurity("factor");
$("go-notices").onclick = () => void openSecurity("notice");
$("go-devices").onclick = () => void openSecurity("device");

async function openSecurity(tab) {
  if ($("security").open && !canLeaveSecurity()) return;
  const turn = ++securityTurn;
  if (!$("factor-finish").hidden) void api("security/setup","DELETE").catch(()=>{});
  wipeFactor();
  securityTab = tab;
  $("security-message").textContent = "";
  for (const [name, button] of [["factor","go-factor"],["device","go-devices"],["notice","go-notices"]]) {
    $(name+"-panel").hidden = true;
    $(button).setAttribute("aria-pressed", String(name === tab));
  }
  if (!$("security").open) $("security").showModal();
  const status = await refreshSecurity();
  if (!status || turn !== securityTurn) return;
  $(tab+"-panel").hidden = false;
  if (tab === "factor") {
    $("factor-title").textContent = status.enabled ? "Двухфакторный вход включён" : "Подключить приложение-аутентификатор";
    $("factor-note").textContent = status.enabled ?
      "Осталось резервных кодов — " + status.remaining + ". Для замены устройства подтвердите пароль и введите новый код со старого устройства или резервный код." :
      "После подтверждения второй фактор понадобится на сайте и в Android. Сначала обновите мобильное приложение. Для выгрузки Excel подключение обязательно.";
    $("old-factor").hidden = !status.enabled;
    $("old-code").required = status.enabled;
    $("factor-begin").querySelector("button").disabled = false;
    $("factor-finish").querySelector("button").disabled = false;
  } else if (tab === "device") await loadDevices();
  else await loadNotices(false, 0);
}
function showQr(rows) {
  const canvas = $("factor-qr"), px = 5;
  canvas.width = canvas.height = rows.length * px;
  const ctx = canvas.getContext("2d");
  ctx.fillStyle = "white"; ctx.fillRect(0,0,canvas.width,canvas.height);
  ctx.fillStyle = "black";
  rows.forEach((row,y) => [...row].forEach((bit,x) => { if (bit === "1") ctx.fillRect(x*px,y*px,px,px); }));
}
$("factor-begin").onsubmit = async event => {
  event.preventDefault();
  const turn = securityTurn, btn = event.currentTarget.querySelector("button");
  const input = {password:$("factor-password").value, code:$("old-code").value.trim()};
  $("factor-begin").reset();
  btn.disabled = true;
  $("security-message").textContent = "";
  try {
    const data = await api("security/setup","POST",input);
    if (turn !== securityTurn) return;
    showQr(data.qr);
    $("factor-key").textContent = data.secret;
    $("factor-begin").hidden = true;
    $("factor-finish").hidden = false;
    $("factor-code").focus({preventScroll:true});
  } catch (e) {
    if (turn === securityTurn) report(e, "security-message", e.status === 429 ?
      "Достигнут лимит. Повторите через минуту." : "Проверьте пароль и код. Если код уже использован, дождитесь следующего.");
  } finally { btn.disabled = false; }
};
$("factor-finish").onsubmit = async event => {
  event.preventDefault();
  const turn = securityTurn, btn = event.currentTarget.querySelector("button");
  const code = $("factor-code").value.trim();
  $("factor-code").value = "";
  btn.disabled = confirming = true;
  try {
    const codes = await api("security/confirm","POST",{code});
    if (turn !== securityTurn) return;
    wipeFactor();
    $("factor-begin").hidden = true;
    $("factor-title").textContent = "Двухфакторный вход включён";
    $("factor-note").textContent = "Для следующего входа дождитесь нового кода.";
    $("security-message").textContent = "";
    $("backup-codes").replaceChildren(...codes.map(c => element("code",c)));
    $("backup-panel").hidden = false;
    void refreshSecurity();
  } catch (e) {
    if (turn !== securityTurn) return;
    if (e.status === 410) wipeFactor();
    report(e,"security-message",e.status === 410 ? "Привязка истекла. Запросите новый QR-код." :
      e.status === 400 ? "Проверьте шестизначный код и часы телефона." : "Не удалось подтвердить подключение. Проверьте статус перед повтором.");
  } finally { btn.disabled = confirming = false; }
};

function securityRow(title, note, action, callback) {
  const row = element("div", undefined, "security-row");
  const text = element("div");
  text.append(element("strong",title), element("small",note));
  row.append(text);
  if (action) {
    const button = element("button",action,"quiet");
    button.type = "button";
    button.onclick = async () => {
      button.disabled = true;
      const turn = securityTurn;
      try { await callback(turn); }
      catch (e) { if (turn === securityTurn) report(e,"security-message","Операция не выполнена. Обновите список."); }
      finally { button.disabled = false; }
    };
    row.append(button);
  }
  return row;
}
const localMoment = time => new Date(time).toLocaleString("ru-RU",{dateStyle:"short", timeStyle:"short"});
$("device-search").onsubmit = e => { e.preventDefault(); void loadDevices(); };
async function loadDevices() {
  const turn = ++securityTurn;
  $("device-rows").replaceChildren();
  $("security-message").textContent = "";
  try {
    const rows = await api("security/devices","POST",{login:$("device-query").value.trim()});
    if (turn !== securityTurn) return;
    $("device-rows").replaceChildren(...rows.map(item => securityRow(
      item.login+" · "+item.label+(item.current ? " · Этот браузер" : ""),
      (item.started ? "Вход "+localMoment(item.started)+" · " : "")+"До "+localMoment(item.expires),
      item.current ? "" : "Завершить", async original => {
        if (!confirm("Завершить сеанс "+item.login+" на устройстве «"+item.label+"»?")) return;
        await api("security/devices/"+item.ref,"DELETE");
        if (original === securityTurn) await loadDevices();
      })));
    if (!rows.length) $("device-rows").textContent = "Нет активных сеансов.";
  } catch(e) { if (turn === securityTurn) report(e,"security-message","Не удалось загрузить сеансы."); }
}
$("notice-new").onclick = () => void loadNotices(false,0);
$("notice-seen").onclick = () => void loadNotices(true,0);
$("notice-back").onclick = () => void loadNotices(reviewed,Math.max(0,noticePage-1));
$("notice-next").onclick = () => void loadNotices(reviewed,noticePage+1);
async function loadNotices(seen, page) {
  const turn = ++securityTurn;
  reviewed = seen;
  noticePage = page;
  $("security-message").textContent = "";
  $("notice-new").setAttribute("aria-pressed",String(!seen));
  $("notice-seen").setAttribute("aria-pressed",String(seen));
  $("notice-rows").replaceChildren();
  $("notice-next").hidden = true;
  $("notice-back").hidden = page === 0;
  try {
    const rows = await api("security/notices?reviewed="+seen+"&page="+page);
    if (turn !== securityTurn) return;
    $("notice-next").hidden = rows.length !== 25;
    $("notice-rows").replaceChildren(...rows.map(n => securityRow(n.subject+" · "+localMoment(n.occurredAt),
      n.reason+(seen ? " Проверил "+n.reviewedBy+" · "+localMoment(n.reviewedAt) : ""),
      seen ? "" : "Просмотрено", async original => {
        await api("security/notices/"+n.id,"PUT");
        if (original !== securityTurn) return;
        void refreshSecurity();
        await loadNotices(false,rows.length === 1 && page ? page-1 : page);
      })));
    if (!rows.length) $("notice-rows").textContent = seen ? "Нет просмотренных уведомлений." : "Новых уведомлений нет.";
  } catch(e) { if (turn === securityTurn) report(e,"security-message","Не удалось загрузить уведомления."); }
}
async function protectDownload(summary) {
  const gen = generation;
  const status = await refreshSecurity();
  if (gen !== generation || !status) return null;
  if (!status.enabled) { void openSecurity("factor"); return null; }
  $("file-summary").textContent = summary;
  $("file-error").textContent = "";
  $("file-form").reset();
  if ($("file-dialog").open) return null;
  $("file-dialog").showModal();
  return new Promise(resolve => { fileResponse = resolve; });
}
function resolveFile(value) {
  $("file-form").reset();
  if ($("file-dialog").open) $("file-dialog").close();
  fileResponse?.(value);
  fileResponse = null;
}
$("file-cancel").onclick = () => resolveFile(null);
$("file-dialog").oncancel = e => { e.preventDefault(); resolveFile(null); };
$("file-form").onsubmit = e => {
  e.preventDefault();
  const filePassword = $("file-password").value, password = $("file-user-password").value;
  if (filePassword !== $("file-repeat").value || filePassword !== filePassword.trim() || filePassword === password) {
    $("file-error").textContent = "Повторите пароль файла точно. Он должен отличаться от пароля входа и не содержать пробелов по краям.";
    return;
  }
  resolveFile({filePassword, password, code:$("file-code").value});
};
