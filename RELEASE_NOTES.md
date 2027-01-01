## What's new in 1.1.61

- Trakt sign-in fixed. The redirect address is now aurelio://trakt (it was shared with Aurel Server): add it to your Trakt application, then connect again.
- Fixed Trakt signing out by itself when two parts of the app renewed the sign-in at once.
- "Create a Trakt application" opens Trakt's current page. The code entry, which Trakt no longer supports, is gone.
- Opening the app now always starts the server.
- Movies and shows that Aurel Server keeps in other folders of its Jellyfin libraries now show up too (needs Aurel Server 5.6.51 or newer).
- The app asks once to be left out of battery optimisation, so the server keeps running in the background.
