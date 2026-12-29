<p align="center"><img src="icon.png" width="112" alt="똑똑이 아이콘"></p>
<h1 align="center">똑똑이</h1>
<p align="center">서랍 속 안드로이드폰을 AI가 쓰는 폰으로 바꿔 주는 앱이에요. 메인폰이 아이폰이어도 쓸 수 있어요.</p>
<p align="center"><a href="https://github.com/ttokttoki/ttokttok/releases/latest/download/ttokttok.apk"><strong>앱 내려받기 (약 210MB)</strong></a></p>

그냥 만들어봤어요. 안 쓰는 폰에 설치하고 뮤즈, 피클, 닷츠, 듀엣, ChatGPT, Claude 같은 AI를 연결하면 AI가 그 폰의 앱을 열고, 화면을 읽고, 버튼을 눌러요.

## 쓰기 전에 꼭 읽어 주세요

- **서버가 없어요.** 만든 사람이 운영하는 서버나 데이터베이스가 없어요. 폰과 AI는 사용자의 Tailscale 계정으로 이어져요. AI가 읽은 화면과 알림 내용은 연결한 AI 회사로 전달돼요.
- **메신저에는 되도록 쓰지 마세요.** 카카오톡을 비롯한 많은 메신저와 게임이 자동 조작을 제한해요. 계정이 정지되거나 삭제되어도 만든 사람은 책임지지 않아요. 걱정된다면 쓰지 마세요.
- **중요한 앱은 넣지 마세요.** 은행, 결제, 인증 앱은 서브폰에 두지 않는 게 안전해요.

## 필요한 것

- **메인폰:** 아이폰, 안드로이드 모두 돼요. 똑똑이를 설치하지 않고 늘 쓰던 AI 앱에서 말하면 돼요.
- **서브폰:** 안드로이드 9 이상인 64비트(arm64) 폰이어야 해요. 여기에 똑똑이를 설치해요. 갤럭시 S20부터 최신폰까지를 목표로 만들었고, S20 울트라에서 확인했어요.
- 무료 Tailscale 계정
- 연결할 AI

## 설치

1. 서브폰에서 위의 링크로 앱을 내려받아요.
2. ‘출처를 알 수 없는 앱’ 안내가 나오면 설정에서 방금 쓴 인터넷 앱의 스위치를 켜고 설치해요. 설치가 끝나면 스위치를 다시 꺼 두세요.
3. 앱에 나오는 버튼을 차례로 눌러 권한을 켜고, Tailscale에 로그인하고, AI를 골라요.

내려받은 파일이 맞는지 확인하려면 [릴리스](https://github.com/ttokttoki/ttokttok/releases)의 `SHA256SUMS.txt`와 비교하세요.

## 직접 만들기

JDK 25, Android SDK, Go가 필요해요.

```sh
cd tsfunnel && CGO_ENABLED=0 GOOS=android GOARCH=arm64 go build -ldflags="-s -w" -o libtsfunnel.so .
cd ../android-app && ./build.sh
```

## 라이선스

MIT License. 원저작자 표시와 전문은 [LICENSE](LICENSE)에 있어요. 있는 그대로 제공되며 사용 결과를 보증하거나 책임지지 않아요.
