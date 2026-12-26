# עוזר זמן

אפליקציית אנדרואיד לניהול לוח זמנים (קורסים, שיעורים, מבחנים, משימות):

- לוח שנה חודשי ושבועי, עם צבע לפי קטגוריה ומבחנים באדום
- שעון משימות: התחלה, סיום, או הזנה ידנית
- הוספה / עריכה / מחיקה של אירועים, עם שעות אופציונליות
- ייבוא אירועים מקובץ JSON (`📥`) — אפשר לבחור קובץ ישירות מ-Google Drive
- סנכרון ל-**Google Drive** (תיקייה `עוזר זמן`: `schedule.json` + `לוח-זמנים.ics`)
- כפתור עדכון (`↻`) מוריד ומתקין מ-GitHub Releases

הנתונים האישיים נשמרים רק בטלפון וב-Drive הפרטי — לא בריפו ולא ב-APK.

- חבילה: `com.yotam.timehelper`
- כל push ל-`main` בונה APK חתום ומפרסם GitHub Release (`v1.0.<מספר הרצה>`)

## פורמט ייבוא

```json
{
  "events": [
    {
      "id": "unique-id",
      "date": "2027-01-01",
      "title": "שם האירוע",
      "course": "שם הקורס",
      "kind": "CLASS",
      "group": "category-id",
      "start": "09:00",
      "end": "12:00",
      "note": ""
    }
  ]
}
```

`kind`: `CLASS` / `EXAM` / `TASK` / `OTHER`.  
`group` הוא מזהה קטגוריה מתוך רשימת `categories` בקובץ הנתונים. שמות הקטגוריות והצבעים נשמרים רק בטלפון וב-Drive, לא בריפו. קטגוריה שמסומנת `vacation` מוצגת רק ביום בלי שיעורים. `start`, `end`, `note` לא חובה.
ייבוא חוזר עם אותו `id` מעדכן את האירוע במקום לשכפל.

## Google Cloud (לסנכרון Drive)

באותו פרויקט Cloud של אפליקציות קודמות: **Clients → Create client → Android**  
Package: `com.yotam.timehelper`, SHA-1 של מפתח החתימה (מוצג באפליקציה אם הסנכרון נכשל).

## עדכונים

`↻` באפליקציה, או [Obtainium](https://github.com/ImranR98/Obtainium) עם  
`https://github.com/yotam-biu/time-helper`.
