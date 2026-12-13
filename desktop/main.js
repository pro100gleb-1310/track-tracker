// «Автопарк» для Windows: окно с той же страницей park/, что и на телефоне.
// Страница отдаётся по своему адресу app://park/, чтобы Firebase хранил офлайн-кэш между запусками.
const { app, BrowserWindow, protocol, net, shell, Menu } = require("electron");
const path = require("path");
const { pathToFileURL } = require("url");

protocol.registerSchemesAsPrivileged([
  { scheme: "app", privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: true } }
]);

if (!app.requestSingleInstanceLock()) app.quit();
// Windows shows notifications (new trips from drivers) only for an app with its own id.
app.setAppUserModelId("ua.putevoy.park.desktop");

let win;
function create() {
  win = new BrowserWindow({
    width: 1280, height: 860, minWidth: 380, minHeight: 500,
    title: "Автопарк", backgroundColor: "#f3f4f1", icon: path.join(__dirname, "icon.png"),
    autoHideMenuBar: true,
    webPreferences: { contextIsolation: true, sandbox: true, spellcheck: false }
  });
  // Links to other sites open in the normal browser, not inside the app.
  win.webContents.setWindowOpenHandler(({ url }) => { shell.openExternal(url); return { action: "deny" }; });
  win.webContents.on("will-navigate", (e, url) => { if (!url.startsWith("app://")) { e.preventDefault(); shell.openExternal(url); } });
  win.loadURL("app://park/index.html");
}

app.on("second-instance", () => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } });
app.whenReady().then(() => {
  Menu.setApplicationMenu(null);
  const root = path.join(__dirname, "www");
  protocol.handle("app", req => {
    let p = decodeURIComponent(new URL(req.url).pathname);
    if (p === "/" || !p) p = "/index.html";
    const file = path.normalize(path.join(root, p));
    if (!file.startsWith(root)) return new Response("Not found", { status: 404 });
    return net.fetch(pathToFileURL(file).toString());
  });
  create();
});
app.on("window-all-closed", () => app.quit());
