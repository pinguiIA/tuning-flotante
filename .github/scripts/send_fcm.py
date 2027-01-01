"""Envía UN aviso push (FCM HTTP v1) al tema "tf-updates" cuando se publica una versión.
La llave de la cuenta de servicio llega por el secreto FCM_SERVICE_ACCOUNT_JSON; nunca va en la app."""
import datetime, json, os, sys

import google.auth.transport.requests
import requests
from google.oauth2 import service_account

info = json.loads(os.environ["FCM_SERVICE_ACCOUNT_JSON"])
creds = service_account.Credentials.from_service_account_info(
    info, scopes=["https://www.googleapis.com/auth/firebase.messaging"])
creds.refresh(google.auth.transport.requests.Request())

ver = json.load(open("dist/version.json", encoding="utf-8"))
date = datetime.date.today().isoformat()
body = (f"Versión {ver['versionName']} (compilación {ver['versionCode']}), publicada el {date}. "
        "Ya está disponible una nueva actualización. Entra para conocer las mejoras y actualizar tu aplicación.")
msg = {"message": {
    "topic": "tf-updates",
    "notification": {"title": "Nueva actualización de Tuning Flotante", "body": body},
    "data": {"tf_update": "1", "versionName": str(ver["versionName"]),
             "versionCode": str(ver["versionCode"]), "publishedAt": date},
    "android": {"priority": "HIGH", "collapse_key": "tf_update",
                "notification": {"channel_id": "updates", "icon": "ic_stat", "tag": "tf_update"}},
}}
r = requests.post(
    f"https://fcm.googleapis.com/v1/projects/{info['project_id']}/messages:send",
    headers={"Authorization": f"Bearer {creds.token}"}, json=msg, timeout=30)
print(r.status_code, r.text)
sys.exit(0 if r.ok else 1)
