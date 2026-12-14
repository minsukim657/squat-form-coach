# 스쿼트 자세 코치

헬스 초보자가 첫 스쿼트 영상에서 잘한 부분과 수정할 부분을 확인하고, 재촬영으로 같은 항목을 다시 점검하는 Android 수업 프로젝트.

## 첫 버전

1. 측면 촬영 안내를 보고 앱에서 촬영하거나, 기존 영상 불러오기
2. MediaPipe로 기기 내 관절 추정 및 반복 구간 분리
3. 깊이와 보이는 쪽 뒤꿈치 접촉을 평가하고 근거 장면 표시
4. 재촬영 후 동일 항목 비교

정면 무릎 정렬은 정면 촬영을 지원할 때 추가한다. 상승 초반 골반과 어깨의 움직임은 먼저 관찰 지표로 제공하고, 교정 판정은 전문가 비교를 거쳐 검토한다. 데드리프트와 벤치프레스는 후속 범위다.

## 기준과 검증

[자세 피드백 명세](docs/form-feedback.md)에 논문의 항목, 앱의 측정 방법, 사용자 문구, 판정 보류 조건을 기록한다.

## 확장: 분석 결과에 대해 질문하기

온디바이스 분석을 먼저 완성한다. 채팅에서는 사용자가 선택한 근거 이미지와 시간, 분석 요약, 질문을 서버를 통해 OpenAI API에 전달한다. 원본 영상은 기기에 보관하고 API 키는 서버에만 둔다.

## 진행 기록

최종 제출은 **PDF 보고서 + 공개 GitHub 저장소 링크** 방식으로 준비한다. 보고서 구성, 스크린샷 목록, AI 사용 기록은 [제출 체크리스트](docs/submission.md)에서 관리한다.

- [x] 수업 계획서 작성 및 자세 기준 근거 조사
- [x] 1단계: Android 기본 화면, 측면 영상 불러오기 및 재생
- [x] 설계: 자세 피드백 명세 작성
- [x] 1.5단계: 촬영 안내와 앱 내 녹화
- [x] 2단계: MediaPipe 온디바이스 관절 추정과 타임스탬프 추출
- [ ] 3단계: 반복 구간 분리, 깊이·뒤꿈치 피드백과 근거 장면 표시
- [ ] 4단계: 결과 저장, 이전·현재 촬영 비교, 실기기 확인
- [ ] 5단계: 선택한 근거 장면과 분석 요약을 사용하는 GPT 채팅

## 실행

Android Studio에서 저장소 폴더를 열고 Gradle 동기화 후 `app`을 실행한다. SDK 36이 필요하다. 앱에서 **영상 불러오기**를 눌러 에뮬레이터나 기기에 저장된 영상을 고른다. 미리보기에서 화면을 탭하면 재생 및 탐색 버튼이 표시된다.

**스쿼트 촬영하기**를 누르면 측면 구도 안내와 후면 카메라 미리보기가 열린다. 카메라 권한을 허용하고 녹화를 누르면 5초 뒤 녹화가 시작된다. 종료 버튼을 누르거나 60초가 지나면 영상을 미리 볼 수 있다. 영상은 소리 없이 앱 내부 임시 저장소에 남는다.

60초 이내의 영상을 연 뒤 **관절 추정하기**를 누르면 MediaPipe Pose Landmarker Lite가 기기에서 약 0.1초 간격으로 영상을 분석한다. 결과에는 감지된 샘플 수와 관절을 그린 첫 감지 장면의 영상 시간이 표시된다. 앱에 모델을 포함하므로 이 단계에는 인터넷 연결이 필요 없다.

영상 프레임을 읽지 못하면 H.264 MP4로 다시 시도한다. 일부 장면만 읽힌 경우 결과 화면에서 분석 범위가 제한됐음을 알린다. 에뮬레이터에서 확인한 실행 결과는 [제출 체크리스트](docs/submission.md)에 기록했다.

모델 출처는 [Google Pose Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/pose_landmarker#models)다. 저장소에 포함된 모델은 Google 배포본 [Lite float16 v1](https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task)이며, [모델 카드](https://huggingface.co/litert-community/MediaPipe-PoseLandmarker-Lite)와 [Apache 2.0 라이선스](docs/Apache-2.0.txt)를 참고한다.

명령줄 검증은 Windows에서 `.\gradlew.bat :app:assembleDebug :app:lintDebug`를 실행한다.
