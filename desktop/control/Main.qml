pragma ComponentBehavior: Bound
import QtQuick
import QtQuick.Controls.Basic
import QtQuick.Dialogs
import M3E

// The PCRM window: turn the desktop web app on or off, start it at login, choose where it syncs.
// Backend is pcrm_control.py; the colours follow the desktop's accent and light or dark.
Window {
    id: win
    width: 480
    height: Math.min(720, col.implicitHeight + 48)
    minimumWidth: 400
    minimumHeight: 420
    visible: true
    title: "PCRM"
    color: cs.surface

    readonly property Scheme cs: Theme.scheme
    property string message: ""
    // Code points from Google's Material Icons (the Round font in fonts/); M3E's Icons lists only its own.
    readonly property var ic: ({ power: "", login: "", folder: "", key: "", open: "",
                                 sync: "", warn: "", log: "", save: "" })

    Binding { target: Theme; property: "schemeJson"; value: Backend.schemeJson }
    // The icon font ships with PCRM and is loaded for this window only, so it never clashes with other apps' copies.
    Binding { target: Theme; property: "iconSource"; value: Qt.resolvedUrl("fonts/MaterialIconsRound-Regular.otf") }
    Rectangle { anchors.fill: parent; color: win.cs.surface }   // grabToImage does not include Window.color

    function act(result) { win.message = result || ""; if (result) hideMsg.restart() }
    Timer { id: hideMsg; interval: 9000; onTriggered: win.message = "" }

    readonly property var stateText: ({
        on: "Running on " + Backend.url,
        starting: "Starting… fetching from GitHub can take a few seconds",
        off: "Off",
        passphrase: "Stopped: it needs the sync passphrase",
        failed: "Stopped after an error. Show log says why.",
        missing: "The service is not installed. Reinstall the pcrm-desktop package."
    })
    readonly property bool bad: ["passphrase", "failed", "missing"].indexOf(Backend.state) >= 0

    // A pill text field, the same as the search on the phone's People tab.
    component Field: TextField {
        id: f
        implicitHeight: 52
        leftPadding: 20
        rightPadding: 20
        color: win.cs.fgSurface
        placeholderTextColor: win.cs.fgSurfaceVariant
        selectionColor: win.cs.primaryContainer
        selectedTextColor: win.cs.fgPrimaryContainer
        font.pixelSize: Theme.titleMedium
        background: Rectangle {
            radius: height / 2
            color: f.activeFocus ? win.cs.surfaceContainerHighest : win.cs.surfaceContainerHigh
            border.width: f.activeFocus ? 2 : 0
            border.color: win.cs.primary
            Behavior on color { ColorAnimation { duration: Theme.effects } }
        }
    }
    component Label2: Text { color: win.cs.fgSurfaceVariant; font.pixelSize: Theme.bodySmall; wrapMode: Text.Wrap }

    // One row of a connected list: 2 px apart, large outer corners and small inner ones.
    component SwitchRow: Rectangle {
        id: r
        property string icon
        property string title
        property string sub
        property bool on
        property bool first
        property bool last
        signal flip(bool on)
        width: parent ? parent.width : 0
        height: 76
        color: win.cs.surfaceContainer
        topLeftRadius: first ? Theme.lgPlus : Theme.xs
        topRightRadius: first ? Theme.lgPlus : Theme.xs
        bottomLeftRadius: last ? Theme.lgPlus : Theme.xs
        bottomRightRadius: last ? Theme.lgPlus : Theme.xs
        StateLayer { tint: win.cs.fgSurface; hovered: rowArea.containsMouse; pressed: rowArea.pressed }
        MouseArea { id: rowArea; anchors.fill: parent; hoverEnabled: true; cursorShape: Qt.PointingHandCursor; onClicked: r.flip(!r.on) }
        Rectangle {
            id: badge
            x: 16; anchors.verticalCenter: parent.verticalCenter
            width: 40; height: 40; radius: Theme.md
            color: r.on ? win.cs.primaryContainer : win.cs.surfaceContainerHighest
            Behavior on color { ColorAnimation { duration: Theme.effects } }
            Icon { anchors.centerIn: parent; icon: r.icon; color: r.on ? win.cs.fgPrimaryContainer : win.cs.fgSurfaceVariant }
        }
        Column {
            anchors { left: badge.right; leftMargin: 16; right: sw.left; rightMargin: 12; verticalCenter: parent.verticalCenter }
            spacing: 2
            Text { text: r.title; color: win.cs.fgSurface; font.pixelSize: Theme.titleMedium; font.weight: Font.DemiBold; width: parent.width; elide: Text.ElideRight }
            Label2 { text: r.sub; width: parent.width; elide: Text.ElideRight; wrapMode: Text.NoWrap }
        }
        MSwitch {
            id: sw
            anchors { right: parent.right; rightMargin: 16; verticalCenter: parent.verticalCenter }
            checked: r.on
            onToggled: (v) => r.flip(v)
        }
    }

    Flickable {
        id: flick
        anchors.fill: parent
        contentHeight: col.implicitHeight + 48
        boundsBehavior: Flickable.StopAtBounds
        clip: true
        ScrollBar.vertical: ScrollBar {}
        WheelScroll { view: flick }

        Column {
            id: col
            x: 24; y: 24
            width: flick.width - 48
            spacing: 16

            // ── header: the app, and whether it is running ──
            Row {
                spacing: 16
                width: parent.width
                // The app's mark, as on Android (a queue, the person at the front largest), in the accent colour.
                Rectangle {
                    id: logo
                    width: 64; height: 64; radius: 32
                    color: win.cs.primary  // the desktop's accent, as the web page's tab icon
                    readonly property real s: width / 72
                    Repeater {
                        model: [[22, 13, 1.0], [45, 8, 0.8], [61, 5, 0.6]]
                        Rectangle {
                            required property var modelData
                            x: (modelData[0] - modelData[1]) * logo.s
                            y: (36 - modelData[1]) * logo.s
                            width: modelData[1] * 2 * logo.s; height: width; radius: width / 2
                            color: win.cs.fgPrimary; opacity: modelData[2]
                        }
                    }
                }
                Column {
                    width: parent.width - logo.width - 16
                    anchors.verticalCenter: parent.verticalCenter
                    spacing: 4
                    Text { text: "PCRM"; color: win.cs.fgSurface; font.pixelSize: Theme.headlineSmall + 4; font.weight: Font.Bold }
                    Row {
                        spacing: 8
                        width: parent.width
                        Item {
                            width: 16; height: 16
                            anchors.verticalCenter: parent.verticalCenter
                            LoadingShape { anchors.centerIn: parent; size: 16; visible: Backend.state === "starting" }
                            Rectangle {
                                anchors.centerIn: parent
                                visible: Backend.state !== "starting"
                                width: 10; height: 10; radius: 5
                                color: Backend.state === "on" ? win.cs.primary : win.bad ? win.cs.error : win.cs.outline
                            }
                        }
                        Text {
                            objectName: "status"
                            width: parent.width - 24
                            text: win.stateText[Backend.state] || Backend.state
                            color: win.bad ? win.cs.error : win.cs.fgSurfaceVariant
                            font.pixelSize: Theme.body
                            wrapMode: Text.Wrap
                        }
                    }
                }
            }

            // ── an older hand-copied unit hides the installed one ──
            Rectangle {
                visible: Backend.oldUnit !== ""
                width: parent.width
                height: oldCol.implicitHeight + 32
                radius: Theme.lgPlus
                color: win.cs.tertiaryContainer
                Column {
                    id: oldCol
                    x: 16; y: 16
                    width: parent.width - 32
                    spacing: 12
                    Row {
                        spacing: 12
                        width: parent.width
                        Icon { icon: win.ic.warn; color: win.cs.fgTertiaryContainer }
                        Text {
                            width: parent.width - 36
                            text: "An older copy of the service in " + Backend.oldUnit + " runs instead of the installed one."
                                  + (Backend.repo ? " Its repository, " + Backend.repo + ", is kept." : "")
                            color: win.cs.fgTertiaryContainer; font.pixelSize: Theme.body; wrapMode: Text.Wrap
                        }
                    }
                    PillButton { objectName: "adopt"; kind: "filled"; text: "Use the installed version"; onClicked: Backend.adoptOldUnit() }
                }
            }

            // ── on and off ──
            Column {
                width: parent.width
                spacing: 2
                SwitchRow {
                    objectName: "running"
                    first: true
                    icon: win.ic.power
                    title: "Running now"
                    sub: Backend.state === "on" ? "Serving " + Backend.url : "The page is not available while this is off"
                    on: Backend.state === "on" || Backend.state === "starting"
                    onFlip: (v) => win.act(Backend.setRunning(v))
                }
                SwitchRow {
                    objectName: "autostart"
                    last: true
                    icon: win.ic.login
                    title: "Start when I log in"
                    sub: "Runs in the background, no window needed"
                    on: Backend.autostart
                    onFlip: (v) => win.act(Backend.setAutostart(v))
                }
            }

            // ── sync ──
            Text { text: "Sync"; color: win.cs.primary; font.pixelSize: Theme.titleSmall; font.weight: Font.Bold; topPadding: 8 }
            Column {
                width: parent.width
                spacing: 6
                Label2 { text: "GitHub repository, encrypted with your passphrase. Leave empty to sync with Syncthing only."; width: parent.width }
                Field { id: repo; objectName: "repo"; width: parent.width; text: Backend.repo; placeholderText: "owner/name" }
            }
            Column {
                width: parent.width
                spacing: 6
                Label2 { text: "Folder Syncthing shares with the phone"; width: parent.width }
                Row {
                    width: parent.width
                    spacing: 8
                    Field { id: folder; objectName: "folder"; width: parent.width - 56; text: Backend.folder; placeholderText: Backend.defaultFolder }
                    IconButton {
                        anchors.verticalCenter: parent.verticalCenter
                        w: 48; h: 48; tonal: true; icon: win.ic.folder; tip: "Choose folder"
                        onClicked: folderDialog.open()
                    }
                }
            }
            Flow {
                width: parent.width
                spacing: 8
                PillButton { objectName: "save"; kind: "tonal"; icon: win.ic.save; text: "Save and restart"; onClicked: win.act(Backend.save(repo.text, folder.text)) }
                PillButton {
                    objectName: "passphrase"
                    kind: Backend.state === "passphrase" ? "filled" : "outlined"
                    icon: win.ic.key
                    text: "Enter passphrase…"
                    enabled_: repo.text.trim() !== ""
                    onClicked: if (enabled_) win.act(Backend.passphrase(repo.text))
                }
            }
            Label2 {
                width: parent.width
                text: "Enter passphrase opens a terminal where you type it. It is checked against the repository and kept in KWallet; this window never sees it."
            }

            Text {
                visible: win.message !== ""
                width: parent.width
                text: win.message
                color: win.cs.error
                font.pixelSize: Theme.body
                wrapMode: Text.Wrap
            }

            // ── footer ──
            Item {
                width: parent.width
                height: 48
                PillButton { anchors.left: parent.left; anchors.verticalCenter: parent.verticalCenter; kind: "text"; icon: win.ic.log; text: "Show log"; onClicked: { logText.text = Backend.log(); logPopup.open() } }
                PillButton {
                    objectName: "open"
                    anchors.right: parent.right; anchors.verticalCenter: parent.verticalCenter
                    h: 48
                    kind: "filled"; icon: win.ic.open; text: "Open PCRM"
                    enabled_: Backend.state === "on"
                    onClicked: if (enabled_) Backend.openApp()
                }
            }
        }
    }

    FolderDialog {
        id: folderDialog
        title: "Folder Syncthing shares with the phone"
        currentFolder: "file://" + (folder.text || Backend.defaultFolder)
        onAccepted: folder.text = selectedFolder.toString().replace("file://", "")
    }

    Popup {
        id: logPopup
        anchors.centerIn: parent
        width: win.width - 32
        height: win.height - 64
        modal: true
        padding: 20
        background: Rectangle { radius: Theme.xl; color: win.cs.surfaceContainerHigh }
        Overlay.modal: Rectangle { color: Qt.rgba(0, 0, 0, .32) }
        enter: Transition { NumberAnimation { property: "opacity"; from: 0; to: 1; duration: Theme.effects } NumberAnimation { property: "scale"; from: .94; to: 1; duration: Theme.spatial; easing.type: Easing.OutBack; easing.overshoot: Theme.overshoot } }
        exit: Transition { NumberAnimation { property: "opacity"; to: 0; duration: Theme.fastEffects } }
        Column {
            anchors.fill: parent
            spacing: 12
            Item {
                width: parent.width; height: 40
                Text { anchors.verticalCenter: parent.verticalCenter; text: "Log"; color: win.cs.fgSurface; font.pixelSize: Theme.titleLarge; font.weight: Font.Bold }
                IconButton { anchors.right: parent.right; icon: Icons.close; tip: "Close"; onClicked: logPopup.close() }
            }
            ScrollView {
                id: logScroll
                width: parent.width
                height: parent.height - 52
                clip: true
                TextArea {
                    id: logText
                    readOnly: true
                    wrapMode: TextArea.Wrap
                    color: win.cs.fgSurfaceVariant
                    font.family: "monospace"
                    font.pixelSize: Theme.bodySmall
                    background: null
                    onTextChanged: cursorPosition = length
                }
            }
        }
    }
}
