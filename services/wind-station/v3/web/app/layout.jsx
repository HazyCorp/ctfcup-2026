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
          <div className="wrap foot-cols">
            <div>
              <h4>Wind Station</h4>
              <p>Сеть наблюдателей за погодой с 2011 года.</p>
            </div>
            <div>
              <h4>Сервис</h4>
              <ul>
                <li><a href="/feed">Лента наблюдений</a></li>
                <li><a href="/cities">Города</a></li>
                <li><a href="/map">Карта станций</a></li>
                <li><a href="/chat">Чат поддержки</a></li>
              </ul>
            </div>
            <div>
              <h4>Компания</h4>
              <ul>
                <li><a href="/about">О компании</a></li>
                <li><a href="/career">Карьера</a></li>
                <li><a href="/tariffs">Тарифы</a></li>
                <li><a href="/billing">Оплата услуг</a></li>
              </ul>
            </div>
          </div>
        </footer>
      </body>
    </html>
  );
}
