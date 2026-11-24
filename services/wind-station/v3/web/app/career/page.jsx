export const metadata = { title: "Карьера — Wind Station" };

const vacancies = [
  {
    role: "Инженер телеметрии",
    place: "Москва / удалённо",
    about:
      "Поддержка приёма показаний с станций: разборы потерь, новые форматы приборов, ниши на границе «сам собрал» и «заводская серия».",
    tags: ["Go", "PostgreSQL", "MQTT"]
  },
  {
    role: "Дежурный по данным",
    place: "Сменный график, удалённо",
    about:
      "То, что держит ленту честной: просматривать подозрительные наблюдения, писать наблюдателям, разбирать споры о показаниях.",
    tags: ["внимательность", "русский язык"]
  },
  {
    role: "Фронтенд-разработчик",
    place: "Удалённо",
    about:
      "Кабинет, лента, карта и админка живут в одном Next-приложении. Нужно, чтобы это было быстро и не выглядело как шаблон.",
    tags: ["React", "Next.js", "CSS"]
  },
  {
    role: "Системный администратор",
    place: "Санкт-Петербург",
    about:
      "Восемь контейнеров на небольшой машине — и это должно жить под нагрузкой раунда, а не только в идеальном ноутбуке разработчика.",
    tags: ["Docker", "Linux", "мониторинг"]
  }
];

export default function Career() {
  return (
    <>
      <section className="pagehead">
        <div className="wrap">
          <h1>Карьера</h1>
          <p className="sub">
            Нас одиннадцать человек. Мы не нанимаем «на вырост» и не прячем
            зарплатные вилки за «по договорённости» — обсуждаем на первом звонке.
          </p>
        </div>
      </section>
      <section className="how">
        <div className="wrap">
          <h2>Открытые вакансии</h2>
          <div className="planlist">
            {vacancies.map((v) => (
              <article className="card" key={v.role}>
                <div className="plan">
                  <div>
                    <h3>{v.role}</h3>
                    <p className="sub">{v.place}</p>
                  </div>
                </div>
                <p>{v.about}</p>
                <p className="ticketsearch" style={{ marginTop: 10 }}>
                  {v.tags.map((t) => (
                    <span className="badge" key={t}>{t}</span>
                  ))}
                </p>
              </article>
            ))}
          </div>
          <div className="prose" style={{ marginTop: 32 }}>
            <h3>Как проходит отбор</h3>
            <ul>
              <li>Письмо с опытом — без тестовых заданий до разговора.</li>
              <li>Сорок минут разговора с тем, кто будет рядом работать.</li>
              <li>Оплата испытательного срока в полную силу, два месяца.</li>
            </ul>
            <p>
              Писать на <a href="mailto:jobs@windstation.example">jobs@windstation.example</a> —
              читаем все письма, отвечаем всем.
            </p>
          </div>
        </div>
      </section>
    </>
  );
}
