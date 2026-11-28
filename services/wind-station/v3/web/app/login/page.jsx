import AuthForm from "../../components/AuthForm.jsx";

export const metadata = { title: "Вход — Wind Station" };

export default function LoginPage() {
  return (
    <AuthForm
      mode="login"
      title="Вход"
      sub="С возвращением, наблюдатель. Прогнозы сами себя не обсудят."
      submitLabel="Войти"
      switchText={<>Ещё нет аккаунта? <a href="/register">Зарегистрироваться</a></>}
    />
  );
}
