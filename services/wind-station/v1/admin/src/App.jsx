import React, { useCallback, useEffect, useState } from 'react'

const KEY = 'ws_token'

function fmt(ts) {
  return new Date(ts * 1000).toLocaleString('ru-RU')
}

async function api(path, opts = {}) {
  const headers = Object.assign({ 'Content-Type': 'application/json' }, opts.headers || {})
  const token = localStorage.getItem(KEY)
  if (token) headers.Authorization = 'Bearer ' + token
  const res = await fetch(path, Object.assign({}, opts, { headers }))
  let body = null
  try { body = await res.json() } catch (e) {}
  return { status: res.status, body }
}

function Login({ onLogin }) {
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')

  async function submit(ev) {
    ev.preventDefault()
    setError('')
    const r = await api('/api/login', {
      method: 'POST',
      body: JSON.stringify({ username: username, password: password })
    })
    if (r.status === 200 && r.body && r.body.token) {
      if (!r.body.is_admin) {
        setError('Этот аккаунт не администратор.')
        return
      }
      localStorage.setItem(KEY, r.body.token)
      await onLogin()
      return
    }
    if (r.status === 401) setError('Неверный логин или пароль.')
    else if (r.status === 422) setError('Логин — от 3 символов, пароль — от 6.')
    else setError('Бэкенд недоступен. Попробуйте позже.')
  }

  return (
    <div className="card">
      <h1>Wind Station — админка</h1>
      <form onSubmit={submit}>
        <label>
          Логин
          <input value={username} onChange={e => setUsername(e.target.value)} required autoFocus />
        </label>
        <label>
          Пароль
          <input type="password" value={password} onChange={e => setPassword(e.target.value)} required />
        </label>
        <button type="submit">Войти</button>
      </form>
      {error && <div className="err">{error}</div>}
    </div>
  )
}

function Dashboard({ username, onLogout }) {
  const [tab, setTab] = useState('observations')
  const [obs, setObs] = useState([])
  const [tickets, setTickets] = useState([])
  const [error, setError] = useState('')

  const load = useCallback(async () => {
    const [o, t] = await Promise.all([
      api('/api/admin/observations'),
      api('/api/admin/tickets')
    ])
    if (o.status === 401 || t.status === 401) {
      onLogout()
      return
    }
    if (o.status === 403 || t.status === 403) {
      setError('Нет прав администратора.')
      return
    }
    if (o.status !== 200 || t.status !== 200) {
      setError('Бэкенд недоступен. Попробуйте позже.')
      return
    }
    setError('')
    setObs(o.body || [])
    setTickets(t.body || [])
  }, [onLogout])

  useEffect(() => {
    load()
  }, [load])

  return (
    <div className="card wide">
      <div className="head">
        <h1>Wind Station — админка</h1>
        <div className="who">
          <span>{username}</span>
          <button className="ghost" onClick={onLogout}>Выйти</button>
          <button className="ghost" onClick={load}>Обновить</button>
        </div>
      </div>
      {error && <div className="err">{error}</div>}
      <div className="tabs">
        <button className={tab === 'observations' ? 'on' : ''} onClick={() => setTab('observations')}>
          Наблюдения ({obs.length})
        </button>
        <button className={tab === 'tickets' ? 'on' : ''} onClick={() => setTab('tickets')}>
          Заявки ({tickets.length})
        </button>
      </div>
      {tab === 'observations' && (
        <table>
          <thead>
            <tr>
              <th>ID</th><th>Наблюдатель</th><th>Город</th><th>Когда</th>
              <th>°C</th><th>м/с</th><th>гПа</th><th>%</th><th>мм</th>
            </tr>
          </thead>
          <tbody>
            {obs.map(o => (
              <tr key={o.id}>
                <td>{o.id}</td><td>{o.username}</td><td>{o.city}</td><td>{fmt(o.created)}</td>
                <td>{o.temperature}</td><td>{o.wind_speed}</td><td>{o.pressure}</td>
                <td>{o.humidity}</td><td>{o.precipitation}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {tab === 'tickets' && (
        <table>
          <thead>
            <tr><th>ID</th><th>Наблюдатель</th><th>Когда</th><th>Заявка</th></tr>
          </thead>
          <tbody>
            {tickets.map(t => (
              <tr key={t.id}>
                <td>{t.id}</td><td>{t.username}</td><td>{fmt(t.created)}</td><td className="text">{t.text}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </div>
  )
}

export default function App() {
  const [username, setUsername] = useState('')

  useEffect(() => {
    if (!localStorage.getItem(KEY)) return
    api('/api/context').then(r => {
      if (r.status === 200 && r.body && r.body.is_admin) setUsername(r.body.username)
      else localStorage.removeItem(KEY)
    })
  }, [])

  async function onLogin() {
    const r = await api('/api/context')
    if (r.status === 200 && r.body && r.body.is_admin) setUsername(r.body.username)
    else localStorage.removeItem(KEY)
  }

  function onLogout() {
    localStorage.removeItem(KEY)
    setUsername('')
  }

  if (!username) return <Login onLogin={onLogin} />
  return <Dashboard username={username} onLogout={onLogout} />
}
