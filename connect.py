from telethon.sync import TelegramClient

api_id = 2040
api_hash = 'b18441a1ff607e10a989891a5462e627'

phone = input("\nEntrez votre numéro complet (ex: +22896XXXXXX) : ")
client = TelegramClient('ma_session', api_id, api_hash)
client.connect()

if not client.is_user_authorized():
    sent = client.send_code_request(phone)
    print("Canal d'envoi utilisé :", sent.type)
    code = input("Entrez le code reçu : ")
    try:
        client.sign_in(phone, code)
    except Exception:
        pwd = input("Mot de passe 2FA requis : ")
        client.sign_in(password=pwd)

print("\n[SUCCÈS] Connecté ! Récupération des derniers codes Telegram...")
for msg in client.get_messages(777000, limit=2):
    print("Message Telegram :", msg.text)
