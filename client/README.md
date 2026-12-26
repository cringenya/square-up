# Сочтёмся. Мобильное приложение

Сочтёмся помогает группе записывать общие расходы, распределять оплату и вести историю расчётов. Для Android и iOS используется один интерфейс на Compose Multiplatform.

## Запуск сервера

Скопируйте `.env.example` в `.env`, если локальный файл ещё не создан. Укажите пароль базы и данные первого администратора. Пароль администратора должен содержать от 15 до 128 символов. Из корня репозитория запустите сервер.

```sh
docker compose up -d --build --wait
curl -fsS http://127.0.0.1:8080/health
```

Ответ `{"status":"UP"}` подтверждает готовность. Swagger доступен по адресу [http://127.0.0.1:8080/swagger](http://127.0.0.1:8080/swagger). Для HTTP в локальной сети оставьте `COOKIE_SECURE=false`. Для удалённого сервера используйте HTTPS и `COOKIE_SECURE=true`.

## Тестовые аккаунты

1. В Swagger выполните `POST /square-up/auth/login` с логином и паролем администратора. Для новой базы это значения `ADMIN_LOGIN` и `ADMIN_PASSWORD` из `.env`. В существующей базе используйте пароль зарегистрированного администратора.
2. Выполните `POST /square-up/participants` с именем и фамилией тестового участника. Скопируйте `id` из ответа.
3. В приложении откройте «Зарегистрироваться». Введите ID участника, уникальные логин и email, затем пароль от 15 до 128 символов. После подтверждения регистрации выполните вход.
4. Создайте второго тестового пользователя тем же способом. Для приглашения в событие скопируйте его ID из профиля.

## Android

Установите Android SDK Platform 37.0 и Build-Tools 36.0.0 в SDK Manager. Для сборки подойдёт JDK из Android Studio. Проект открывается из каталога `client/`, конфигурация запуска использует модуль `androidApp`.

Из каталога `client/` выполните команды. Запустите эмулятор в Device Manager до установки APK.

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
./gradlew :androidApp:assembleDebug :composeApp:testAndroidHostTest
"$ANDROID_HOME/platform-tools/adb" install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
"$ANDROID_HOME/platform-tools/adb" shell am start -n ru.itmo.squareup/squareup.mobile.MainActivity
```

Эмулятор подключается к `http://10.0.2.2:8080`. На Android 17 разрешите доступ к локальной сети при первом входе. Для сборки под другой адрес передайте `-PsquareUpApiUrl=http://10.0.2.2:8084` в команду Gradle.

## iOS

На Apple Silicon из каталога `client/` выполните команды. Xcode использует `JAVA_HOME`, JDK Android Studio или системный JDK в порядке доступности.

```sh
./gradlew :composeApp:linkDebugFrameworkIosArm64
open iosApp/iosApp.xcodeproj
```

1. В Xcode откройте Settings → Apple Accounts и войдите в Apple Account, если учётная запись ещё отсутствует.
2. В проекте выберите target `iosApp`, откройте Signing & Capabilities, включите Automatically manage signing и выберите свою команду в поле Team. Если идентификатор `ru.itmo.squareup` занят, укажите свой уникальный Bundle Identifier.
3. В target `iosApp` откройте Build Settings, выберите All и найдите `SQUARE_UP_API_URL`. Для iPhone укажите LAN-адрес Mac, например `http://192.168.1.10:8080`. Для удалённого API укажите его HTTPS-адрес.
4. Подключите и разблокируйте iPhone, подтвердите доверие Mac и включите Developer Mode. Выберите iPhone рядом со схемой `iosApp` и нажмите Run. При первом входе разрешите приложению доступ к локальной сети.

Для симулятора выберите модель iPhone рядом со схемой. Стандартное значение `SQUARE_UP_API_URL` равно `http://localhost:8080`. Xcode автоматически собирает Kotlin framework и копирует ресурсы Compose. В приложении выполните обычный вход. При первом обращении к локальному серверу разрешите доступ к локальной сети.

Для физического iPhone в той же доверенной Wi-Fi сети запустите API с привязкой к LAN-адресу Mac. Узнайте адрес Wi-Fi командой `ipconfig getifaddr en0` или в настройках сети macOS. Подставьте адрес своего Mac.

```sh
SERVER_PUBLISH_HOST=192.168.1.10 docker compose up -d --wait api
curl -fsS http://192.168.1.10:8080/health
```

Соберите iOS с тем же адресом в `SQUARE_UP_API_URL`. Адрес для отладочной сборки можно хранить в локальном `client/iosApp/Api.local.xcconfig`. Задайте настройку для SDK iOS, чтобы симулятор продолжал использовать `localhost`. В файлах `.xcconfig` записывайте `http://` как `http:/$()/`, чтобы Xcode сохранил оба слеша. Если сервер опубликован на адресе Wi-Fi через локальный `compose.override.yaml`, при смене сети обновите адрес в обоих файлах и заново запустите API.

Для одновременной проверки Android передайте этот адрес при сборке APK через `-PsquareUpApiUrl`. Чтобы запустить API только на `localhost`, выполните `SERVER_PUBLISH_HOST=127.0.0.1 docker compose -f compose.yaml up -d --wait api`.

## Отдельная база для показа

Если для демонстрации нужна чистая база, создайте отдельный экземпляр из корня репозитория.

1. Скопируйте `.env.example` в `.env.mobile-demo`. Укажите отдельные пароль базы и данные администратора. Установите `DB_PUBLISH_PORT=15433`, `SERVER_PORT=8084`, `COOKIE_SECURE=false` и `SERVER_PUBLISH_HOST` со значением LAN-адреса Mac.
2. Запустите отдельный проект Docker Compose.

   ```sh
   docker compose -f compose.yaml --env-file .env.mobile-demo -p square-up-demo up -d --build --wait
   ```

3. Откройте `http://IP_МАКА:8084/swagger` на Mac и подготовьте тестовые аккаунты. Для iPhone соберите приложение со значением `SQUARE_UP_API_URL=http://IP_МАКА:8084`. Для паузы и возобновления используйте `docker compose -f compose.yaml --env-file .env.mobile-demo -p square-up-demo pause api` и `docker compose -f compose.yaml --env-file .env.mobile-demo -p square-up-demo unpause api`.
4. После показа остановите окружение командой `docker compose -f compose.yaml --env-file .env.mobile-demo -p square-up-demo stop`. Тестовые данные сохранятся в его томах.

Если iPhone не видит сервер, проверьте `http://IP_МАКА:8084/health` в Safari на телефоне. Если Safari открывает страницу, а приложение не подключается, проверьте разрешение в «Настройки → Конфиденциальность и безопасность → Локальная сеть». Если страницу не открывает и Safari, проверьте IP Mac и доступность API по этому адресу с Mac. Wi-Fi с изоляцией клиентов может запрещать прямое соединение между устройствами. В таком случае используйте доступный с телефона HTTPS-сервер.

## Как устроен клиент

В `commonMain` находятся экраны Compose, навигация, состояние форм, сетевые DTO, правила валидации и Ktor API. Android использует OkHttp и системный выбор файлов через Activity Result API. iOS использует Darwin и системный выбор файлов через UIKit. Начальная точка Android также обрабатывает системную кнопку «Назад».

Пример пути запроса «Сохранить расход». Форма проверяет сумму, плательщика и доли, затем состояние блокирует повторную отправку. Ktor передаёт целые копейки и ID операции. После ответа сервера клиент перечитывает событие. При конфликте обновление показывает актуальную версию рядом с черновиком. При неизвестном результате повторное сохранение доступно после обновления данных.

Адрес задаётся при сборке. Выбранная тема сохраняется на устройстве. После закрытия приложения вход восстанавливается по сохранённой сессии. По умолчанию она действует 24 часа. Повторный вход понадобится после истечения срока или перезапуска API. Сохранённые события и расходы загружаются с сервера. Выгруженные документы можно открыть без интернета в системном файловом приложении. Продолжение загрузки по частям доступно, пока открыта форма загрузки.

Сценарии проверки и воспроизведения сетевых сбоев описаны в [USE_CASES.md](../USE_CASES.md). Скриншоты находятся в [screens](../screens/README.md).
