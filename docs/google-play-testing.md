# Google Play: testing and production

## The rule

A **personal** developer account created after 13 November 2023 has to run a **closed** test with at least 12 testers
who stay opted in for 14 days in a row before it can apply for production. Internal testing does not count. A tester
who leaves and comes back starts again at day one, so invite about 20. Organisation accounts and older personal
accounts can skip this. Play Console > Dashboard shows which case applies.

## Invite for testers

> Hi! I made NoteRead, a notepad for Android that also reads ebooks aloud, and I need testers before Google lets me publish it.
>
> It takes two minutes to join:
> 1. Send me the email address of the Google account on your phone.
> 2. When I say you are added, open this link on your phone and tap "Become a tester": [FILL IN: opt-in link]
> 3. Install NoteRead from the link on that page.
>
> Please keep it installed and stay in the test for at least 14 days, because Google counts days in a row. Use it a few
> times: write a note, open a book or a PDF, let it read to you, translate something. Then fill in this short form,
> and be honest, problems help me most: [FILL IN: form link]
>
> The app is free, has no ads and needs no account. Thank you!

## Feedback form

Make it in any form tool and put its link in the invite and in Play Console's feedback field.

1. Which phone and Android version do you use? (short text)
2. What did you try? (tick: notes, find and replace, books, web pages, highlights and notes in books, read aloud, translate)
3. Did anything fail or crash? What were you doing? (long text)
4. Was anything hard to find or understand? (long text)
5. How easy was it to use? (1 to 5)
6. What one thing would you change? (long text)
7. Would you keep using it? (yes, maybe, no) Why?

Keep the answers. The production application asks what testers said and what you changed.

## Production application

Google asks in three parts. Only facts are filled in here; answer the rest from your real test.

**About your closed test**

- How easy was it to find testers? `[FILL IN]`
- Did testers use the features the way you expect users to? `[FILL IN: how many testers, for how long, which features]`
- What did they say, and how did you collect it? `[FILL IN: summary of the form answers and messages]`

**About your app**

- Who is it for? `People aged 13 and older who write notes or edit text files on their phone, and people who read or listen to their own ebooks, PDFs and web pages.`
- What does it offer? `One app for plain text and books. It opens and edits text files with tabs, search and macros, and it reads EPUB, PDF, MOBI and AZW3 books aloud with voices that work offline. It has highlights and notes in books, and translation on the device. There are no ads and no accounts.`
- How many installs do you expect in the first year? `[FILL IN]`

**About production readiness**

- What did you change because of the closed test? `[FILL IN: list each change and the version that has it]`
- How did you decide it is ready? `[FILL IN: your reasons.]` Facts you can use: `Every change runs automated tests. The release build was installed from a signed bundle and checked on an Android emulator for small screens, large text, rotation and use without a connection.`

A decision usually takes up to seven days.
