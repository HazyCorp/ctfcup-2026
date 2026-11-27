import "./globals.css";
import Nav from "../components/Nav.jsx";

export const metadata = {
  title: "Wind Station — сеть наблюдателей за погодой"
};

export default function RootLayout({ children }) {
  return (
    <html lang="ru">
      <body>
        <Nav />
        <main>{children}</main>
        <footer className="foot">
          <div className="wrap">
            Wind Station — сеть наблюдателей за погодой ·{" "}
            <a href="/feed">Лента наблюдений</a> · <a href="/chat">Чат</a>
          </div>
        </footer>
      </body>
    </html>
  );
}
