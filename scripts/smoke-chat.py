#!/usr/bin/env python3
"""Exercise two consecutive typed turns against a running local demo stack with live Ollama."""
import http.cookiejar
import json
import os
import urllib.parse
import urllib.request
from html.parser import HTMLParser


class ChatPage(HTMLParser):
    def __init__(self, markup):
        super().__init__()
        self.form = {}
        self.distance_labels = []
        self.reading_distance = False
        self.feed(markup)

    def handle_starttag(self, tag, attributes):
        attrs = dict(attributes)
        if tag == "form" and attrs.get("id") == "chat-form":
            self.form = attrs
        if tag == "span" and "distance" in attrs.get("class", "").split():
            self.reading_distance = True

    def handle_data(self, data):
        if self.reading_distance:
            self.distance_labels.append(data.strip())

    def handle_endtag(self, tag):
        if tag == "span":
            self.reading_distance = False


base = os.environ.get("LIFESYNC_SMOKE_URL", "http://127.0.0.1:8080").rstrip("/")
opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
for page, endpoint in (("/experience", "/experience/chat"), ("/customer-agent", "/customer-agent/chat")):
    with opener.open(base + page + "?" + urllib.parse.urlencode({"customerId": "C001", "fresh": "true"}), timeout=45) as response:
        form = ChatPage(response.read().decode()).form
    if not form:
        raise SystemExit(f"{page}: demo customer chat was not loaded")

    def ask(question):
        payload = {
            "customerId": "C001",
            "conversationId": form["data-conversation"],
            "token": form["data-token"],
            "question": question,
        }
        request = urllib.request.Request(base + endpoint, data=json.dumps(payload).encode(),
                                         headers={"Content-Type": "application/json"})
        with opener.open(request, timeout=180) as response:
            return response.read().decode()

    goals = ask("show all my goals")
    if goals.count('class="chat-goal"') != 4 or 'class="merchant"' in goals:
        raise SystemExit(f"{page}: first typed question did not return goal cards")
    merchants = ask("shops near me less than 5 miles")
    if 'class="merchant"' not in merchants or "Google Maps directions" not in merchants:
        raise SystemExit(f"{page}: second typed question did not return located merchant cards")
    labels = ChatPage(merchants).distance_labels
    if not labels or any(label.endswith(" mi") and float(label.removeprefix("<").removesuffix(" mi")) > 5
                         for label in labels):
        raise SystemExit(f"{page}: returned a shop beyond the requested five-mile distance")
    print(f"{page}: typed goal list followed by located merchant results within five miles")
