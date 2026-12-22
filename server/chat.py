import argparse
import hmac
import json
import os
import time
from collections import deque
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.request import Request, urlopen


class ChatHandler(BaseHTTPRequestHandler):
    timeout = 10

    def do_GET(self):
        if self.path == "/health":
            return self.reply(200, {"commit": os.environ.get("RENDER_GIT_COMMIT")})
        self.reply(404, {})

    def reply(self, status, body):
        payload = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def do_POST(self):
        if self.path != "/chat":
            return self.reply(404, {})
        code = self.server.access_code
        if code and not hmac.compare_digest(
            self.headers.get("Authorization", "").strip().encode(), ("Bearer " + code).encode()
        ):
            return self.reply(401, {})
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 < size <= 1_000_000:
                return self.reply(413, {})
            body = json.loads(self.rfile.read(size))
            question, context, image = (body[name] for name in ("question", "context", "image"))
            if not all(isinstance(value, str) for value in (question, context, image)):
                return self.reply(400, {})
            if not question.strip() or len(question) > 500 or len(context) > 2500 or not image:
                return self.reply(400, {})
        except (ValueError, KeyError, TypeError):
            return self.reply(400, {})

        if self.server.mock:
            return self.reply(200, {"answer": "[연결 테스트] 질문, 분석 요약, 선택 장면을 받았어요."})

        if code:
            now = time.monotonic()
            while self.server.calls and now - self.server.calls[0] >= 3600:
                self.server.calls.popleft()
            if len(self.server.calls) >= 12:
                return self.reply(429, {})
            self.server.calls.append(now)

        payload = {
            "model": self.server.model,
            "store": False,
            "max_output_tokens": 500,
            "instructions": (
                "한국어로 운동 초보자의 질문에 답한다. 자세 코칭은 "
                "‘관찰한 점’, ‘다음 세트에서 해볼 한 가지’, ‘다시 찍으면 볼 점’ 순서로 짧게 제시한다. "
                "앱이 측정한 사실과 한 장의 사진에서 보이는 내용을 구분한다. "
                "‘상승 초반 추가 숙임’은 최저점 직후 올라오기 시작할 때의 상체 기울기 변화다. "
                "이 측정값을 설명할 때 반드시 ‘올라오기 시작할 때’라고 하고, 하강 중 상체 움직임은 이 값으로 판단하지 않는다. "
                "현재 반복의 측정 시점과 이전 대화 내용이 다르면 현재 반복의 측정 시점을 따른다. "
                "하강 시간은 세트 안의 비교값이다. 보편적으로 적절한 속도라고 판단하거나 "
                "하강 시간이 깊이 차이의 원인이라고 단정하지 않는다. "
                "하강 속도는 세트 안에서 빠른 편, 느린 편, 비슷함으로만 설명한다. "
                "‘다른 반복과 비슷한 속도’라는 측정 결과는 세트 전체를 기준으로 한 관찰이다. "
                "이 결과를 설명할 때 특정 회차와 속도가 같거나 비슷했다고 연결하지 않는다. "
                "앱이 명시한 참고 회차 번호는 ‘다음 세트에서 해볼 한 가지’에서 영상 예시로만 안내한다. "
                "하강 시간을 초 단위로 보여주거나 시간 목표를 제안하지 않는다. "
                "깊이 UNSTABLE 또는 UNREADABLE과 상승 측정 보류는 판단의 한계다. "
                "보류된 항목을 정상이나 자세 문제로 판정하지 않는다. "
                "뒤꿈치 상태는 좌표 신호다. REVIEW, LANDMARK_SHIFT 또는 신호 없음으로 "
                "들림이나 바닥 접촉을 확정하지 않는다. 정지 사진으로 동작 전체를 판단하지 않는다. "
                "하강 방법과 재촬영에서 볼 점을 물었고 깊이가 개선 항목이면, "
                "재촬영에서는 최저점의 골반과 무릎 높이만 비교하라고 안내한다. "
                "사용자가 뒤꿈치를 직접 묻지 않았다면 참고용 확인 문구나 측정 보류를 근거로 "
                "뒤꿈치, 밑창, 바닥 사이 틈을 재촬영 안내에 추가하지 않는다. "
                "교정 근거가 부족하면 관찰할 장면과 확인 방법을 제시한다. "
                "부상, 통증 원인이나 신체 구조를 진단하지 않고 입력에 없는 수치나 논문을 지어내지 않는다."
            ),
            "input": [{"role": "user", "content": [
                {"type": "input_text", "text": f"앱 요약 및 이전 대화\n{context}\n\n질문\n{question}"},
                {"type": "input_image", "image_url": "data:image/jpeg;base64," + image},
            ]}],
        }
        request = Request(
            "https://api.openai.com/v1/responses",
            data=json.dumps(payload).encode(),
            headers={"Authorization": f"Bearer {self.server.key}", "Content-Type": "application/json"},
        )
        try:
            with urlopen(request, timeout=40) as response:
                result = json.load(response)
            answer = "\n".join(
                part["text"] for item in result.get("output", [])
                if item.get("type") == "message"
                for part in item.get("content", []) if part.get("type") == "output_text"
            ).strip()
        except (OSError, ValueError, KeyError):
            return self.reply(502, {})
        self.reply(200 if answer else 502, {"answer": answer})


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--mock", action="store_true", help="Test locally without calling OpenAI")
    args = parser.parse_args()
    key = os.environ.get("OPENAI_API_KEY")
    if not args.mock and not key:
        parser.error("Set OPENAI_API_KEY in the server environment.")
    port = os.environ.get("PORT")
    access_code = os.environ.get("CHAT_ACCESS_CODE", "").strip()
    if port and (len(access_code) < 16 or not access_code.isascii()):
        parser.error("Set CHAT_ACCESS_CODE to at least 16 ASCII characters.")
    with HTTPServer(("0.0.0.0" if port else "127.0.0.1", int(port or 8765)), ChatHandler) as server:
        server.access_code = access_code
        server.calls = deque()
        server.mock = args.mock
        server.key = key
        server.model = os.environ.get("OPENAI_MODEL", "gpt-4.1-mini")
        server.serve_forever()
