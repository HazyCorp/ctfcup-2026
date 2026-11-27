export default function Home() {
  return (
    <>
      <section className="hero">
        <div className="wrap">
          <h1>Погода начинается здесь</h1>
          <p className="sub">
            Wind Station — сообщество метеонаблюдателей: заводи свою станцию,
            публикуй показания, следи за прогнозами и обсуждай погоду
            в живом чате.
          </p>
          <p className="actions">
            <a className="btn primary" href="/register">Завести станцию</a>
            <a className="btn" href="/login">У меня уже есть аккаунт</a>
          </p>
          <ul className="stats">
            <li><b>12 480</b><span>станций</span></li>
            <li><b>3,1 млн</b><span>наблюдений</span></li>
            <li><b>96</b><span>стран</span></li>
          </ul>
        </div>
      </section>
      <section id="features" className="features">
        <div className="wrap">
          <h2>Что умеет Wind Station</h2>
          <div className="grid">
            <article className="card">
              <h3>Метеостанции</h3>
              <p>
                Регистрируй станцию в любой точке мира: ветер, температура,
                давление, влажность и осадки — всё в одном профиле.
              </p>
            </article>
            <article className="card">
              <h3>Наблюдения и отчёты</h3>
              <p>
                Публикуй показания, строй сводки по дням и неделям, сравнивай
                их со станциями соседей по региону и прикрепляй фотографии
                приборов.
              </p>
            </article>
            <article className="card">
              <h3>Чат наблюдателей</h3>
              <p>
                Личные комнаты поддержки: предупреждай о фронтах, делись
                аномалиями и спорь о климате в реальном времени.
              </p>
            </article>
          </div>
        </div>
      </section>
      <section id="how" className="how">
        <div className="wrap">
          <h2>Как это работает</h2>
          <ol className="steps">
            <li>
              <b>Регистрация.</b> Создаёшь аккаунт — станцию можно завести
              прямо из личного кабинета.
            </li>
            <li>
              <b>Наблюдения.</b> Заносишь показания вручную или подтягиваешь
              с внешнего метеo-провайдера.
            </li>
            <li>
              <b>Сообщество.</b> Данные попадают в{" "}
              <a href="/feed">общую ленту</a>, вопросы — в{" "}
              <a href="/chat">чат</a>.
            </li>
          </ol>
        </div>
      </section>
    </>
  );
}
