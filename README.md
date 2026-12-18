# shmsw

- `index.html` — لوحة الأدمن كاملة في ملف واحد (بدون مجلدات). ارفعه على أي استضافة ثابتة.
- `integrations/` — Supabase edge function `shmsw-integrations` (deployed).
- `gateway/` — Supabase edge function `shmsw-gateway` (already deployed) + adapter tests.
- `android/` — Kotlin/Compose app. Build: push to GitHub, run the "Build Android APK" workflow, download the artifact.

## One-time Supabase setup (Authentication → URL Configuration → Redirect URLs)
Add: `shmsw://auth` (Android app) and your admin site URL (e.g. `https://<your-site>/`).

## Android app status
Written but NOT yet compiled (no Android SDK in the authoring sandbox) — the first CI build may need small fixes.

Done: sign-in; chat; camera photo / file / PDF (consent dialog before anything is sent); multi-step agent loop (max 8 steps)
with 25 allow-listed tools (read-only ones run alone, the rest need a tap, sensitive ones always ask); live camera (CameraX);
screen sharing (MediaProjection foreground service, ask from the notification); hands-free voice + read-aloud;
external snapshot cameras; reminders/proactive notifications with quiet hours and a daily cap; routines; local encrypted
memory + audit log; share-sheet / text-selection entry (smart clipboard, translate); emergency stop; "what shmsw knows" summary.

Not done: wake word (needs an engine decision), multi-agent roles, cross-device sync, proactive suggestions from linked
calendars, RTSP cameras.

## Integrations (added later; also NOT compiled / not tested against real providers)
- **Admin page**: `index.html` at the project root is the whole admin dashboard in one file (no other files needed); open it from any static host. Editable sources live outside the zip.
- **Level 1 — system links**: `open_integration` builds deep links from admin-managed templates (WhatsApp, Telegram, YouTube, Maps, Spotify, Gmail, Instagram are seeded). Dangerous schemes are rejected in the database and again in the app.
- **Level 2 — AI sees and controls the screen**: `ShmswAccessibility` (user enables it in system settings). Works only in a session the user starts, with a permanent banner, ending on Stop or after 10 idle minutes. Every step needs a tap; password fields, shmsw itself, banking/wallet/password-manager/system apps are refused; the admin can also block any app by package name. Google Play restricts non-accessibility uses of this API: expect a policy review if you publish there.
- **Level 3 — cloud APIs**: Edge Function `shmsw-integrations` (OAuth start/callback, token refresh, proxy). Client secrets and tokens are encrypted in the database and never reach the phone or the browser. Writes need the admin's "allow write" switch, enforced server-side. Presets: Google Calendar, Google Drive, GitHub, Notion (disabled until an admin enters client id/secret).
- **QR**: scan (ZXing, offline) and generate; `shmsw://connect?slug=...` opens the connect screen but never connects by itself. The admin page shows a QR per integration.
- **Admin switches**: enabled / allow open / allow AI screen control / allow write. Cloud switches apply immediately on the server; app switches apply the next time the phone downloads the list (each agent task, and the Integrations screen).
- **To enable a cloud service**: register an OAuth app at the provider with redirect URI `https://ccshmpaejvwpsthbvsww.supabase.co/functions/v1/shmsw-integrations/callback`, then enter its client id/secret on the admin page and turn the integration on.

## التصميم الجديد، الواجهة المولدة، البحث، وصلاحيات الأدمن

- الهوية: شعار الثلاث خطوط (`android/.../Brand.kt`)، وشاشة الدخول فيها «from KMTAa». الحركة تتوقف إذا أوقف المستخدم الأنيميشن من إعدادات الهاتف.
- الواجهة المولدة (`GenUi.kt`): الذكاء الاصطناعي يرد بكتلة ```ui ويرسمها التطبيق بمكونات جاهزة (نص، جدول، قائمة، خطوات، أعمدة، تقدم، ملاحظة، أزرار). لا HTML ولا كود.
- البحث: أداة `search_web` في التطبيق ← دالة `search/index.ts` (Tavily). المفتاح يُدخل من صفحة «البحث في الإنترنت» في لوحة الأدمن ويبقى على الخادم.
- صلاحيات اللوحة: أي مستخدم مسجّل غير محظور = «أدمن عادي» (عرض فقط). المالك يفعّل من «الإعدادات» أن يعدّل حدود المستخدمين أيضاً. النماذج والتكاملات والخطط والأدوار والحظر ومفتاح البحث تبقى للأدمن الأساسي.

## الجولة الأخيرة: النداء الصوتي، الشعار العائم، التخصيص

- **نداء «hi shmsw»**: خدمة أمامية (ميكروفون) تسمع باستمرار وتطابق العبارات (تُعدَّل من الإعدادات). عند النداء يظهر الشعار ويتفاعل مع الصوت. تتوقف أثناء فتح التطبيق وأثناء نطق المساعد.
  - حدود: التعرّف يعمل بجلسات قصيرة فقد تضيع كلمات؛ بعض الهواتف تُصدر نغمة أو تقيّد الخلفية؛ أندرويد 14+ لا يشغّل خدمة الميكروفون تلقائياً بعد إعادة التشغيل فيُفعَّل من الإعدادات؛ مستوى صوت المساعد في الشعار محاكى.
- **الشعار العائم**: يُسحب لأي مكان، ✕ للإخفاء، ضغطتان تفتحان شريط كتابة وكلام، ضغطة واحدة تبدأ الاستماع. يظهر أيضاً عند مشاركة الشاشة والخروج من التطبيق. يحتاج إذن «العرض فوق التطبيقات».
- **مشاركة الشاشة**: نافذة اختيار: الجهاز كله أو تطبيق واحد (تطبيق واحد على أندرويد 14+ فقط).
- **الصوت**: STT/TTS من النظام (محرك ولغة وسرعة ونبرة قابلة للاختيار). لا نماذج Vosk/Whisper مضمّنة.
- **التكاملات يتحكم بها المستخدم**: مفاتيح لكل تطبيق، وربط/فصل وإذن كتابة للسحابية. أُزيلت صفحة التكاملات من لوحة الأدمن، وبيانات OAuth للخدمات السحابية تُضبط يدوياً على الخادم (جدول app_integrations) من المالك.
- **QR**: أزرار «هل هذا آمن؟» و«لخّص المحتوى» (المحتوى بيانات غير موثوقة، والمساعد يبحث عن النطاق).
- **واجهة مولّدة**: ~٢٥ كتلة (جداول، إحصاءات، مخططات، تبويبات، نماذج إدخال، قوائم تحقق، عدّاد...). كل تفاعل يمر بخطوة الموافقة المعتادة.
- **نافذة التفعيل**: أي ميزة تحتاج إعداداً مغلقاً في الهاتف (عرض فوق التطبيقات، إمكانية الوصول، ميكروفون، كاميرا، إشعارات، البطارية) تُظهر نافذة تشرح الخطوات وتفتح الشاشة المناسبة، وتغلق نفسها عند العودة والإعداد مفعّل (Needs.kt).
- **أدوات جديدة**: wait, media_control, read_clipboard, settings_panel.
- **تخصيص**: السمة، لون التمييز، حجم الخط، الحركة، الاهتزاز، طول الرد، الاسم، تعليمات دائمة.

> لم يُترجَم تطبيق أندرويد قط على جهاز المطوّر؛ المترجم الوحيد هو GitHub Actions، أرسل لقطة الأخطاء إن ظهرت.

## دخول لوحة الأدمن (اسم مستخدم + كلمة مرور)
- أُزيل الدخول عبر Google/GitHub من الصفحة. الدالة `shmsw-admin-auth` (نسخة في `adminauth/index.ts`) تدير: `status`, `bootstrap` (حساب المالك أول مرة، يحتاج رمز إعداد في السر `SHMSW_SETUP_CODE`), `signup`, `login`, `update` (تغيير الاسم/الكلمة بعد تأكيد الكلمة الحالية).
- الحسابات الجديدة تُنشأ ببريد داخلي وهمي `@pw.shmsw.invalid` ولا تُرسل رسائل. محاولات الدخول مقيّدة (8 فاشلة/10 دقائق لكل اسم).
- تطبيق الأندرويد ما زال يدخل بـ Google/GitHub.

## تحويل الكلام إلى نص عبر الخادم (احتياطي)
على الهواتف بلا خدمة تعرّف صوتي (مثل بعض أجهزة هواوي) يستعمل التطبيق دالة `shmsw-stt`. أضف من صفحة الأدمن نموذجاً بالمعرّف (slug) **`stt`** من نوع openai_compatible، مثل Groq: `https://api.groq.com/openai/v1` والنموذج `whisper-large-v3-turbo`، مع مفتاحك. المعرّف `tts` محجوز.

## التوقيع
يُوقَّع كل build بالمفتاح الثابت `android/app/shmsw-release.jks`، ورقم الإصدار = رقم تشغيل GitHub، فيمكن تحديث أي نسخة بنسخة أحدث. (المفتاح داخل المستودع للتجربة الشخصية؛ للنشر العام انقله إلى GitHub Secrets.)

## التحميل والتثبيت
- بعد كل build على فرع main/master يُنشأ **GitHub Release** فيه `shmsw.apk` (release) و`shmsw-debug.apk` و`SHA256.txt`. استعمل رابط الـ Release للتحميل بدل رفع الـ APK على Vercel.
- لو رفعت الـ APK على Vercel فملف `vercel.json` يضبط نوع الملف ويمنع تحويله.
- إن فشل التثبيت: جرّب `shmsw.apk` (release)، وعطّل «الوضع النقي/Pure mode» أو فحص الأمان في هواوي، وقارن SHA256 للملف المحمّل بالموجود في الـ Release.

## التثبيت على أجهزة بفحص أمان صارم
خدمة إمكانية الوصول تُشحن معطّلة (`enabled=false`) ولا يفعّلها التطبيق إلا عندما يطلب المستخدم التحكم بالشاشة. الضمان الوحيد للتثبيت بلا عوائق على كل الأجهزة هو النشر عبر متجر (Google Play/Galaxy Store/AppGallery).

## رسائل المساعد للمستخدم
- `voice_message`: رسالة صوتية تُقرأ وتبقى في المحادثة بزر ▶ لإعادة تشغيلها.
- `popup_message`: يظهر الشعار فوق التطبيقات وتخرج منه فقاعة (أو إشعار إن لم يُسمح بالعرض فوق التطبيقات).
- التذكيرات عند موعدها تُظهر الشعار والفقاعة أيضاً. الحد: 5 رسائل كل 10 دقائق، ولا رسائل خارج التطبيق في ساعات الهدوء.

## العمل في الخلفية والموافقات
- أثناء تنفيذ أي طلب تعمل خدمة أمامية (إشعار مع زر إيقاف) فيكمل المساعد لو خرجت من التطبيق. عند الانتهاء أو الفشل أو الحاجة لموافقتك أو لتفعيل إذن، تظهر فقاعة من الشعار (وإشعار للحالات العاجلة).
- الإعدادات ← «الموافقة على خطوات المساعد»: اسألني دائماً / تلقائي للعادي / تلقائي لكل شيء. الاستثناء: الخطوة الحساسة المبنية على محتوى خارجي تسأل دائماً.
- فتح تطبيق آخر من الخلفية يحتاج إذن «العرض فوق التطبيقات»؛ بدونه ينتظر المساعد عودتك.

## صفحة التحميل ومشكلة «التطبيق غير مثبت»
`download.html` صفحة تحميل جاهزة (ارفعها مع index.html على Vercel وغيّر رابط الزر إلى رابط الـ Release). تعرض للزائر الحل المناسب لهاتفه (سامسونج Auto Blocker، Play Protect، فحص ريلمي/أوبو، نسخة قديمة، ملف تالف). الـ workflow يفحص كل APK بعد البناء (التوقيع، المحاذاة، عدم وجود testOnly) ويطبع النتيجة في السجل.
المصادر: ghacks.net (7 أسباب)، bugnet.io (أسباب من جهة المطوّر)، منتدى مطوري سامسونج (مشكلة التوقيع على أندرويد 11).

## الصوت
- الأساس: خدمات الكلام الموجودة في الهاتف (التعرّف والنطق من أندرويد). لا مكتبات تحويل متخصصة ولا تنزيل نماذج.
- خيار ثانٍ يفعّله المستخدم من الإعدادات: نموذج ذكاء اصطناعي عبر الخادم (`shmsw-stt` / `shmsw-tts` بنموذجين من الأدمن بالمعرّفين stt وtts). إن غابت خدمة الهاتف تظهر نافذة تشرح الخيارين.

## خدمات Google للصوت (عبر الخادم)
- الدالتان `shmsw-stt` و`shmsw-tts` تدعمان Google Cloud: أنشئ مفتاح API في Google Cloud وفعّل Speech-to-Text وText-to-Speech، ثم من لوحة الأدمن أضف نموذجين:
  - المعرّف `stt`: العنوان `https://speech.googleapis.com` (يُستعمل العربي المصري ar-EG تلقائياً).
  - المعرّف `tts`: العنوان `https://texttospeech.googleapis.com` ومعرّف النموذج اسم الصوت مثل `ar-XA-Wavenet-A`.
- المفتاح يبقى على الخادم ولا يصل للتطبيق. الخدمة مدفوعة بعد الحصة المجانية.
- على الهواتف التي فيها خدمات جوجل يستعمل التطبيق أصلاً «خدمات الكلام من جوجل» عبر واجهات أندرويد، دون حاجة لشيء.

## Voice chain, streaming, tools, memory (Dec 17)
- **Voice**: server model first (admin page «الصوت», slugs `stt`/`tts`) → phone recognizer (Vosk removed to keep the APK small) / TTS. A failed engine is skipped for 90 s (30 min if not configured); the user sees nothing. The old Pixel-Ai project only used the browser Web Speech API, whose Android equivalent is the phone engine (the last fallback).
- **Streaming**: `shmsw-gateway` accepts `"stream": true` and answers with SSE (`{"delta"}…{"done"}`); the app shows the text as it arrives and falls back to one-piece replies if the stream breaks. Redeploy `gateway/` after changing it.
- **Tools**: +23 offline tools in `ToolsExtra.kt` (calculator, percent, unit_convert, world_clock, date_math, hijri_date, calendar_agenda, stopwatch, random_pick, password_gen, hash_text, base64_tool, url_codec, text_stats, uuid_gen, storage/ram/network info, tip_split, loan_calc, bmi, roman_numeral, todo) and `search_history` (asks first).
- **Memory**: long-term memory sends only relevant items once it grows past 25; recent chat titles are shared with the model and `search_history` looks inside old chats. 
- **Agent**: 25 steps, plan-first rule for long tasks, repeated-failure guard, old tool results shortened.
- **Settings** is split into tabs. Notifications permission is requested at first launch.

## الأجهزة المرتبطة / shmsw code login (Dec 18)
- جدول `link_codes` (رقم تسلسلي 12 رقماً + كلمة سر ربط مخزّنة bcrypt فقط) وRPCs: `my_link_info` و`rotate_link_secret` (للمستخدم المسجّل) و`verify_link` (service_role فقط).
- Edge function `shmsw-link-login` (verify_jwt=false): يتحقق + حد محاولات، ثم يرجع جلسة. المصدر في `linklogin/index.ts`.
- التطبيق: شاشة «الأجهزة المرتبطة» (القائمة ⋮ والإعدادات). الموقع shmsw code يدخل بالرقم وكلمة السر فقط، بلا تسجيل حساب.
