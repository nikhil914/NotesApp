# Sync: your steps

The app offers sync only when it was built with the address of a server. Until these steps are done, every build works
as before and shows nothing about it. They take about an hour, and most of that is waiting.

What it costs: nothing within Amazon's free limits, which are far above what an app with some thousand users needs.
Two things to know first:

- Amazon asks for a card. A new account starts on a free plan that **closes after 6 months** unless you upgrade it to
  the paid plan. The limits used here stay free on the paid plan too. Upgrade in time, or the server is gone.
- Above 1 million requests a month Amazon charges for the rest. Step 5 sets a warning at 1 dollar.

Client IDs and the server address are not secret, because anyone can read them from the installed app. They still belong
in the settings below and not into the repository, so that a copy of the project does not use your server.

## A. Google

1. Open https://console.cloud.google.com/ and create a project, for example `NoteRead`.
2. Open https://console.cloud.google.com/auth/overview and choose **Get started**.
   - App name: `NoteRead`. Support email: one the public may see.
   - Audience: **External**. Finish with **Create**.
   - Under **Branding** add the home page and the privacy policy, `https://nikhil914.github.io/noteread/privacy/`. Leave the
     logo out: with one, Google wants to review the app first.
   - Under **Audience** choose **Publish app**. Otherwise only test users you list can sign in. The app asks for nothing but
     the identity and the email address, which needs no review.
3. Under **Clients** create these:

   | Type | Name | Fields | Used for |
   | --- | --- | --- | --- |
   | Web application | `NoteRead server` | nothing yet, see step 10 | Android, and the page for deleting accounts |
   | Desktop app | `NoteRead desktop` | none | Windows, macOS and Linux |
   | Android | `NoteRead GitHub` | package `com.redbrickdev.NoteRead`, SHA-1 of your upload key | the APK from GitHub |
   | Android | `NoteRead Play` | the same package, SHA-1 of Google Play's key | installs from Google Play |

   - SHA-1 of the upload key: `keytool -list -v -keystore upload.jks -alias upload`
   - SHA-1 of Google Play's key: Play Console, the page **App signing** of the app, "App signing key certificate". It is there
     after the first upload.
     If the page shows several keys (a classical one, a post-quantum one, and an older one from before an upgrade), add one
     Android client for each SHA-1, with the same package. Which key a phone sees depends on its Android version.
   - The app never uses the IDs of the two Android clients, but without them Google refuses the sign-in on the phone.
   - Keep the desktop client's secret at hand for step 11. Google shows it only once.

## B. Amazon

4. Create an account at https://aws.amazon.com/ and turn on two-step sign-in for it.
5. Open **Billing and Cost Management > Budgets**, and create a budget from the template "Monthly cost budget" with 1 dollar
   and your email address.
6. Look at the region at the top right. A new account is tied to one region, for example `eu-north-1` (Stockholm). Use
   that one. If your account lets you choose, take one near your users, for example `ap-south-1` (Mumbai).
7. Open **Amplify Hosting**, the earlier Amplify: https://eu-north-1.console.aws.amazon.com/amplify/apps?region=eu-north-1
   (put the region of step 6 in both places). The address has to contain `/amplify/`. The new Amplify, with `/amplifygen3/` in the
   address and a screen "Configure your app", does not read `amplify.yml` and does not deploy this server.
   Choose **Create new app > GitHub**, allow access to `NotesApp` only, and choose the branch `main`.
   - Check **My app is a monorepo** and enter `server`.
   - The build settings come from `amplify.yml`.
   - The app needs a service role. If Amplify offers to create one, accept. Otherwise create it under **IAM > Roles > Create
     role > AWS service > Amplify**, with the use case **Amplify - Backend Deployment** and the policy
     `AmplifyBackendDeployFullAccess`, and choose it in the app under **App settings > IAM roles > Service role**.
   - Under **Advanced settings** add these environment variables:

     | Variable | Value |
     | --- | --- |
     | `GOOGLE_CLIENT_IDS` | the web client ID, a comma, the desktop client ID. The web one has to be first |
     | `AMPLIFY_MONOREPO_APP_ROOT` | `server` (Amplify may have added it) |
     | `AMPLIFY_DIFF_DEPLOY` | `true`, so that changes to the app alone do not build the server |
     | `AMPLIFY_DIFF_DEPLOY_ROOT` | `server` |

8. Prepare the region once: open https://eu-north-1.console.aws.amazon.com/amplify/create/bootstrap?region=eu-north-1 (with your
   region) and confirm. It is done when CloudFormation shows the stack `CDKToolkit` as `CREATE_COMPLETE`. The service role is
   not allowed to do this. Then **Save and deploy**, or **Redeploy this version**. The first time takes about 10 minutes.
9. Open the address of the site with `/config.js` at the end, for example `https://main.d123.amplifyapp.com/config.js`. It shows
   `syncUrl`, the address of the server.
10. Go back to the web client of step 3 and add the address of the site, without anything after `.com`, to **Authorized
    JavaScript origins**. The site itself is the page where people delete their account, which Google Play asks for.

## C. GitHub

11. At https://github.com/nikhil914/NotesApp/settings/variables/actions add three variables:

    | Variable | Value |
    | --- | --- |
    | `SYNC_URL` | `syncUrl` of step 9 |
    | `SYNC_WEB_CLIENT_ID` | the web client ID |
    | `SYNC_DESKTOP_CLIENT_ID` | the desktop client ID |

    And at https://github.com/nikhil914/NotesApp/settings/secrets/actions the secret `SYNC_DESKTOP_CLIENT_SECRET`.
12. Run the workflow **Release** by hand on the branch, or release a new version. Its app has "Sign in to sync…" in the File menu.

For builds on your own computer, put the same into `~/.gradle/gradle.properties` as `notepad.sync.url`,
`notepad.sync.web_client_id`, `notepad.sync.desktop_client_id` and `notepad.sync.desktop_client_secret`. To sign in with a debug build on a
phone, add one more Android client with the SHA-1 of the debug key.

## D. Before a version with sync goes to Google Play

13. Add this to the privacy policy, with the region of step 6 and the address of step 10 filled in:

    > **Sync (optional).** If you sign in with Google, NoteRead keeps your notes that are not saved as a file, and your places,
    > bookmarks, highlights, notes and edits in books, the same on all your devices. They are encrypted on your device with a
    > key that is protected by a passphrase only you know. Nobody else can read them, including the developer. If you forget the passphrase and
    > have no device left that syncs, they can not be recovered.
    >
    > The sync server runs on Amazon Web Services in `[FILL IN: region]`. It stores the encrypted data, the ID number of your
    > Google account, when you signed in last, and how large the items are and when they changed. It does not store your
    > name, email address or passphrase. Amazon keeps technical logs of requests for up to a month. The data is not shared with anyone else
    > or used for anything but sync.
    >
    > Data is kept until you delete it or your account. Deleted notes stay in the trash for 30 days, unless you empty it, and are then removed the next time the app syncs. To delete the account and everything in it, use File > Sync account >
    > Delete account in the app, or `[FILL IN: address of the site]`. It is gone from the server within a day. Text files, the books
    > themselves and your settings are never uploaded.
14. Change the forms as [google-play-app-content.md](google-play-app-content.md#with-sync) says.

## E. Developer mode (optional)

An account that gives an access code can keep any files on the server, up to 25 MB each. Everyone else can not: the server checks the
code and the size. All developers together have 5 GB (`fileLimits` in `server/amplify/sync/files.ts`). Without the steps below nobody can
turn it on.

1. Make up a code of at least 16 characters, for example with a password manager. The server ignores shorter ones. Keep it out of
   the repository, which is public.
2. Open the app in Amplify, **Hosting > Secrets > Manage secrets**, and add the secret `DEVELOPER_CODE` with the code as its value. It counts
   within some minutes.
3. In NoteRead, open File > Sync account and tap the email address 7 times. Enter the code. From then on there is File > Developer files.

- Changing the secret ends developer mode for every account until it gives the new code. The files stay.
- Five wrong tries lock an account out of trying for an hour.
- The files are in an S3 bucket, encrypted by the device like the notes. Unlike the database, S3 has no allowance that stays free, so the
  files cost some cents a month once the credits of a new account are used up. The budget of step 5 covers this.
- Google Play wants to know about parts of an app that need a code: Play Console, **App content > App access**.

## Try it

- Sign in on two devices with the same account, choose a passphrase on the first and enter it on the second. Write a note on one, and open File > Synced notes on the other.
- Change the same note on both while one is offline. Both texts have to be there afterwards.
- Delete the account on the page of step 10, and see that the app asks to sign in again.

## If something fails

| What you see | Reason |
| --- | --- |
| The build stops at `Missing script: "build"` | The app was made in the new Amplify, which does not read `amplify.yml`. Make it again as in step 7. |
| The build stops at `Unable to resolve AWS account to use` | The app has no service role, see step 7. |
| The build says that the region "has not been bootstrapped" | Step 8 is missing for this region. |
| Nothing happens after the account is chosen, or "You are not signed in. Google says: …" | No Android client has the SHA-1 this copy of the app is signed with. From 1.2.2 on, the message names the package and every SHA-1 to add. A copy from Google Play has other keys than one from GitHub. |
| The phone says that sign-in did not work | The package name or the SHA-1 of the Android client is wrong, or the client for this way of installing is missing. New clients can take some minutes. |
| "The server did not accept this Google account" | `GOOGLE_CLIENT_IDS` does not have the ID the app was built with. Redeploy after a change. |
| "This is not the passphrase of your account" | Another device chose a different one. A device that syncs can set a new one: File > Sync account > Change passphrase. |
| "This is not the access code" with the right code | `DEVELOPER_CODE` is missing or shorter than 16 characters. |
| No "Sign in to sync…" in the menu | The build had no `SYNC_URL`, or no client ID for its platform. |
| The sync server is busy | Amplify > the app > Monitoring, or CloudWatch > Log groups, has the errors. Notes are never written to the log. |
