Проверки CTRL_RA Soundboard 0.16.0

Проверяйте на отдельном эмуляторе с тестовой библиотекой без личных записей. Сценарий изменяет настройки, счётчики использования и состояние записей. Подпишите приложение и тестовый APK одним локальным тестовым ключом. Сам тестовый APK не входит в поставку.

1. В Linux установите JDK, zip и Android SDK по инструкции BUILD.txt. Укажите ANDROID_HOME и CTRL_RA_KEYSTORE. В каталоге android выполните

python3 build.py
bash verification/build-test.sh

2. Скрипт проверит на JVM стереоканалы, повтор, наложение, изменение громкости и конец записи. LibraryCheck проверяет историю, случайный выбор, ссылки на звуки, метки и порядок наборов. Подключите чистый эмулятор Android 10 или новее с поддержкой аудиовыхода и выполните

adb install -r -g CTRL_RA-custom.apk
adb shell appops set com.ctrlra.soundboard.live SYSTEM_ALERT_WINDOW allow
adb install -r verification/test.apk
adb shell am instrument -w com.ctrlra.test/com.ctrlra.soundboard.live.Probe

3. Дождитесь PASS close и проверьте, что нет FAIL или аварийного завершения. На штатной библиотеке ожидается 44 строки PASS. После проверки удалите тестовый пакет с эмулятора.

adb uninstall com.ctrlra.test

Probe проверяет перетаскивание карточки жестом, сохранение набора и метки, импорт JSON без истории, повтор, историю и быстрые действия в плавающем окне. Он также проверяет три вида библиотеки, фильтры, закрепление с чтением сохранённых данных, фоновое воспроизведение и остановку при простое. Отдельные проверки охватывают смену вкладок в плавающем окне, частые звуки, закрепление, изменение размера, фиксацию, прозрачность, привязку к краю, восстановление положения и размера, сворачивание, запуск, остановку и аудиовыход. Для работы не требуется аккаунт Discord.

На чистом тестовом эмуляторе для снимков экрана можно добавить -e screenshots true после -w. На время проверки оставьте открытым только CTRL_RA Soundboard. Тест сохраняет home.png, compact.png, overlay.png и actions.png в Android/data/com.ctrlra.soundboard.live/files на эмулируемом общем накопителе. В пользовательском APK такой функции нет.

Дополнительная проверка JSON на компьютере (необязательно)

Из каталога android после компиляции тестов запустите следующие команды в Linux. Переменная ANDROID_ALL должна указывать на файл android-all-10-robolectric-5803371.jar из Maven Central (org.robolectric:android-all:10-robolectric-5803371). В нём есть реализация JsonReader и JsonWriter. Для сборки самого приложения этот JAR не нужен.

java -m jdk.compiler/com.sun.tools.javac.Main -cp "verification/classes:$ANDROID_ALL" -d verification/classes verification/BackupCheck.java
java -cp "verification/classes:$ANDROID_ALL" com.ctrlra.soundboard.live.BackupCheck

Проверяются импорт без новых полей, перенос пользовательского WAV с меткой и набором, 500 звуков в 50 наборах, 50 записей истории после сохранения и повторного чтения. Тест использует временный каталог на компьютере и не обращается к устройству.

Тесты интерфейса 0.16.0 без устройства (необязательно)

После сборки приложения и классов тестов в Linux с JDK 21 укажите абсолютные пути в ANDROID_ALL_35 и ROBO_JARS. Первая переменная указывает на android-all-15-robolectric-12650502.jar, вторая — на каталог с JAR-файлами JUnit 4.13.2, Robolectric 4.14.1 и их зависимостями, включая classes.jar из AndroidX monitor 1.7.2 и espresso-idling-resource 3.6.1 под разными именами. В корне каталога нужны android-all-instrumented-10-robolectric-5803371-i7.jar и android-all-instrumented-15-robolectric-12650502-i7.jar. Скрипт работает без сети. Из каталога android выполните

bash verification/run-ui.sh

UiTest выполняет пять сценариев на двух моделях Android. Для сохранения PNG задайте CAPTURE_DIR с абсолютным путём к каталогу. Тесты имитируют ввод и проверяют команды микшера. Они не оценивают звук в наушниках или поведение других приложений. Установка тестового APK и ключ поставляемого приложения для этих проверок не нужны.
