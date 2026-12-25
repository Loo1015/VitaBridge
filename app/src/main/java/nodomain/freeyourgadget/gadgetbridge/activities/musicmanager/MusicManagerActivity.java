/*  Copyright (C) 2024 Me7c7

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.activities.musicmanager;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Collectors;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity;
import nodomain.freeyourgadget.gadgetbridge.activities.install.FwAppInstallerActivity;
import nodomain.freeyourgadget.gadgetbridge.activities.wifi.WifiSessionScreen;
import nodomain.freeyourgadget.gadgetbridge.adapter.MusicListAdapter;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceMusic;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceMusicPlaylist;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.GridAutoFitLayoutManager;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSubPageChrome;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

public class MusicManagerActivity extends AbstractGBActivity {
    private static final Logger LOG = LoggerFactory.getLogger(MusicManagerActivity.class);

    public static final String ACTION_MUSIC_DATA
            = "nodomain.freeyourgadget.gadgetbridge.musicmanager.action.music_data";
    public static final String ACTION_MUSIC_UPDATE
            = "nodomain.freeyourgadget.gadgetbridge.musicmanager.action.music_update";

    protected GBDevice mGBDevice = null;

    private View loadingView = null;
    private View emptyCard = null;
    private LinearLayout playlistChipsContainer = null;
    private TextView musicDeviceInfo = null;
    private boolean loadTimedOut = false;

    private final List<GBDeviceMusic> allMusic = new ArrayList<>();

    private final List<GBDeviceMusic> musicList = new ArrayList<>();
    private MusicListAdapter musicAdapter;

    private final List<GBDeviceMusicPlaylist> playlists = new ArrayList<>();
    private ArrayAdapter<GBDeviceMusicPlaylist> playlistAdapter;

    private View playlistSpinnerLayout;
    private Spinner playlistsSpinner;

    private FloatingActionButton fabMusicUpload;
    private FloatingActionButton fabMusicPlaylistAdd;
    private View uploadPill;


    private MaterialToolbar bottomToolbar;
    private TextView selectionInfo;
    private ImageButton selectionAddPlaylist;
    private ImageButton selectionDelete;

    private int maxMusicCount = 0;
    private int maxPlaylistCount = 0;
    private boolean deleteSupported = true;
    private String[] uploadMimeTypes = {"audio/*"};

    private WifiSessionScreen wifiSessionScreen;
    
    public GBDevice getGBDevice() {
        return mGBDevice;
    }

    Handler loadingTimeout = new Handler();
    Runnable loadingRunnable = new Runnable() {
        @Override
        public void run() {
            loadTimedOut = true;
            if (!VitaBridgeUiMode.isEnabled()) {
                GB.toast(getString(R.string.music_error), Toast.LENGTH_SHORT, GB.ERROR);
            }
            stopLoading();
            updateEmptyState();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {

        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_musicmanager);

        Bundle extras = getIntent().getExtras();
        if (extras != null) {
            mGBDevice = extras.getParcelable(GBDevice.EXTRA_DEVICE);
        }
        if (mGBDevice == null) {
            throw new IllegalArgumentException("Must provide a device when invoking this activity");
        }

        if (VitaBridgeUiMode.isEnabled()) {
            uploadPill = VitaBridgeSubPageChrome.actionPill(
                    this,
                    getString(R.string.vb_v2_music_upload),
                    () -> {
                        final View fab = findViewById(R.id.fab_music_upload);
                        if (fab != null) {
                            fab.performClick();
                        }
                    }
            );
            VitaBridgeSubPageChrome.wrap(
                    this,
                    getString(R.string.title_activity_musicmanager),
                    mGBDevice.getAliasOrName(),
                    uploadPill
            );
        }

        wifiSessionScreen = new WifiSessionScreen(this, mGBDevice);

        fabMusicUpload = findViewById(R.id.fab_music_upload);
        assert fabMusicUpload != null;
        fabMusicUpload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType(uploadMimeTypes.length == 1 ? uploadMimeTypes[0] : "audio/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, uploadMimeTypes);
                wifiSessionScreen.holdForPicker();
                openAudioActivityResultLauncher.launch(intent);
            }
        });

        fabMusicPlaylistAdd = findViewById(R.id.fab_music_playlist_add);
        assert fabMusicPlaylistAdd != null;
        fabMusicPlaylistAdd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                addMusicPlaylist();
            }
        });

        hideActionButtons();

        bottomToolbar = findViewById(R.id.bottom_toolbar);

        ImageButton cancelSelection = findViewById(R.id.music_cancel_selection);
        selectionInfo = findViewById(R.id.music_selection_info);
        selectionAddPlaylist = findViewById(R.id.music_multiselect_add_to_playlist);
        selectionDelete = findViewById(R.id.music_multiselect_delete);


        RecyclerView musicListView = findViewById(R.id.music_songs_list);
        loadingView = findViewById(R.id.music_loading);
        emptyCard = findViewById(R.id.vb_music_empty_card);
        playlistChipsContainer = findViewById(R.id.vb_music_playlist_chips);
        final View retryBtn = findViewById(R.id.vb_music_empty_retry);
        if (retryBtn != null) {
            retryBtn.setOnClickListener(v -> wifiSessionScreen.runWhenReady(() -> {
                loadTimedOut = false;
                if (emptyCard != null) emptyCard.setVisibility(View.GONE);
                startLoading(8000);
                GBApplication.deviceService(mGBDevice).onMusicListReq();
            }, null));
        }

        musicDeviceInfo = findViewById(R.id.music_device_info);

        musicListView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy > 0) {
                    hideActionButtons();
                } else if (dy < 0) {
                    showActionButtons();
                }
            }
        });
        musicListView.setLayoutManager(new GridAutoFitLayoutManager(this, 300));

        musicAdapter = new MusicListAdapter(
                musicList,
                new MusicListAdapter.onDataAction() {
                    @Override
                    public void onItemClick(View view, GBDeviceMusic music) {
                        openPopupMenu(view, music);
                    }

                    @Override
                    public void onMultiSelect(int count, boolean limit) {
                        multiSelect(count, limit);
                    }

                }
        );
        musicListView.setAdapter(musicAdapter);

        cancelSelection.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                musicAdapter.clearSelectedItems();
            }
        });

        selectionAddPlaylist.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                List<GBDeviceMusic> musics = musicAdapter.getSelectedItems();
                if(!musics.isEmpty()) {
                    ArrayList<Integer> list = new ArrayList<>();
                    for(GBDeviceMusic music: musics) {
                        list.add(music.getId());
                    }
                    addMusicSongToPlaylist(list);
                }
            }
        });

        selectionDelete.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                List<GBDeviceMusic> musics = musicAdapter.getSelectedItems();
                if(!musics.isEmpty()) {
                    ArrayList<Integer> list = new ArrayList<>();
                    for(GBDeviceMusic music: musics) {
                        list.add(music.getId());
                    }
                    deleteMusicMultipleConfirm(list);
                }
            }
        });

        playlistSpinnerLayout = findViewById(R.id.music_playlists_layout);

        playlistsSpinner = findViewById(R.id.music_playlists);

        ImageButton renamePlaylist = findViewById(R.id.music_playlist_rename);
        assert renamePlaylist != null;
        renamePlaylist.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                renameMusicPlaylist((GBDeviceMusicPlaylist) playlistsSpinner.getSelectedItem());
            }
        });

        ImageButton deletePlaylist = findViewById(R.id.music_playlist_delete);
        assert deletePlaylist != null;
        deletePlaylist.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                deleteMusicPlaylist((GBDeviceMusicPlaylist) playlistsSpinner.getSelectedItem());
            }
        });


        playlistsSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> adapterView, View view, int i, long l) {
                GBDeviceMusicPlaylist item = (GBDeviceMusicPlaylist) adapterView.getItemAtPosition(i);
                musicAdapter.clearSelectedItems();
                if (item.getId() == 0) {
                    deletePlaylist.setVisibility(View.GONE);
                    renamePlaylist.setVisibility(View.GONE);

                } else {
                    deletePlaylist.setVisibility(View.VISIBLE);
                    renamePlaylist.setVisibility(View.VISIBLE);
                }
                updateCurrentMusicList();
            }

            @Override
            public void onNothingSelected(AdapterView<?> adapterView) {

            }
        });

        playlistAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, playlists);
        initPlaylists();

        playlistAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        playlistsSpinner.setAdapter(playlistAdapter);
    }

    private void multiSelect(int count, boolean limit) {
        if(limit) {
            GB.toast(this, R.string.music_multiselect_limit, Toast.LENGTH_LONG, GB.WARN);
        }
        if(count > 0) {
            hideActionButtons();
            if (uploadPill != null) {
                uploadPill.setVisibility(View.GONE);
            }
            bottomToolbar.setVisibility(View.VISIBLE);
            selectionInfo.setText(VitaBridgeUiMode.isEnabled()
                    ? getString(R.string.vb_v2_music_selected, count)
                    : ("" + count));
            if(playlists.size() <= 1) {
                selectionAddPlaylist.setVisibility(View.GONE);
            } else {
                selectionAddPlaylist.setVisibility(View.VISIBLE);
            }
            selectionDelete.setVisibility(deleteSupported ? View.VISIBLE : View.GONE);
        } else {
            bottomToolbar.setVisibility(View.GONE);
            if (uploadPill != null) {
                uploadPill.setVisibility(View.VISIBLE);
            }
            showActionButtons();
        }
    }

    private void hideActionButtons() {
        if (VitaBridgeUiMode.isEnabled()) {
            fabMusicUpload.setVisibility(View.GONE);
            fabMusicPlaylistAdd.setVisibility(View.GONE);
            return;
        }
        fabMusicUpload.hide();
        fabMusicPlaylistAdd.hide();
    }

    private void showActionButtons() {
        if (VitaBridgeUiMode.isEnabled()) {
            fabMusicUpload.setVisibility(View.GONE);
            fabMusicPlaylistAdd.setVisibility(View.GONE);
            return;
        }
        fabMusicUpload.show();
        if(maxPlaylistCount > 0) {
            fabMusicPlaylistAdd.show();
        }
    }


    private void startLoading(long timeout) {
        hideActionButtons();
        loadingView.setVisibility(View.VISIBLE);
        if(timeout > 0) {
            loadingTimeout.postDelayed(loadingRunnable, timeout);
        }
    }
    private void startLoading() {
        startLoading(4000);
    }

    private void stopLoading() {
        loadingTimeout.removeCallbacks(loadingRunnable);
        loadingView.setVisibility(View.GONE);
        musicAdapter.clearSelectedItems();
        showActionButtons();
    }

    private void updateCurrentMusicList() {
        GBDeviceMusicPlaylist current = (GBDeviceMusicPlaylist) playlistsSpinner.getSelectedItem();
        musicList.clear();
        if (current.getId() == 0) {
            musicList.addAll(allMusic);
        } else {
            List<GBDeviceMusic> filtered = allMusic.stream().filter(m -> current.getMusicIds().contains(m.getId())).collect(Collectors.toList());
            musicList.addAll(filtered);
        }
        musicAdapter.notifyDataSetChanged();
        renderPlaylistChips();
        updateEmptyState();
    }

    private void updateEmptyState() {
        if (!VitaBridgeUiMode.isEnabled() || emptyCard == null) return;
        final boolean showEmpty = (loadingView == null || loadingView.getVisibility() != View.VISIBLE)
                && musicList.isEmpty();
        emptyCard.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        if (showEmpty) {
            final TextView t = findViewById(R.id.vb_music_empty_title);
            final TextView d = findViewById(R.id.vb_music_empty_desc);
            if (t != null) t.setText(R.string.vb_v2_music_empty_title);
            if (d != null) d.setText(loadTimedOut
                    ? R.string.vb_v2_music_empty_desc
                    : R.string.vb_v2_music_empty_list_desc);
        }
    }

    private void renderPlaylistChips() {
        if (!VitaBridgeUiMode.isEnabled() || playlistChipsContainer == null) return;
        playlistChipsContainer.removeAllViews();
        final int selectedPos = playlistsSpinner != null ? Math.max(0, playlistsSpinner.getSelectedItemPosition()) : 0;
        final int gap = VitaBridgeUiMode.dp(this, 6);
        final int padH = VitaBridgeUiMode.dp(this, 13);
        final int heightPx = VitaBridgeUiMode.dp(this, 32);

        for (int i = 0; i < playlists.size(); i++) {
            final int idx = i;
            final GBDeviceMusicPlaylist pl = playlists.get(i);
            final boolean selected = i == selectedPos;
            final int count = pl.getId() == 0 ? allMusic.size()
                    : (pl.getMusicIds() != null ? pl.getMusicIds().size() : 0);
            final String label = pl.getName() + " (" + count + ")";
            final TextView chip = new TextView(this);
            chip.setText(label);
            chip.setTextSize(12.5f);
            chip.setTypeface(null, Typeface.BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(padH, 0, padH, 0);
            chip.setMaxLines(1);
            chip.setBackgroundResource(selected ? R.drawable.vb_bg_pill_selected : R.drawable.vb_bg_pill_sunk);
            chip.setTextColor(ContextCompat.getColor(this,
                    selected ? R.color.vb_button_primary_ink : R.color.vb_ink2));
            chip.setOnClickListener(v -> {
                if (selected && pl.getId() != 0) {
                    showPlaylistActions(pl);
                    return;
                }
                if (playlistsSpinner != null) {
                    playlistsSpinner.setSelection(idx);
                }
                musicAdapter.clearSelectedItems();
                updateCurrentMusicList();
            });
            if (pl.getId() != 0) {
                chip.setOnLongClickListener(v -> {
                    showPlaylistActions(pl);
                    return true;
                });
            }
            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, heightPx);
            lp.setMarginEnd(gap);
            playlistChipsContainer.addView(chip, lp);
        }
        if (maxPlaylistCount > 0) {
            final TextView addChip = new TextView(this);
            addChip.setText(R.string.vb_v2_music_new_playlist);
            addChip.setTextSize(12.5f);
            addChip.setTypeface(null, Typeface.BOLD);
            addChip.setGravity(Gravity.CENTER);
            addChip.setPadding(padH, 0, padH, 0);
            addChip.setBackgroundResource(R.drawable.vb_bg_pill_sunk);
            addChip.setTextColor(ContextCompat.getColor(this, R.color.vb_ink2));
            addChip.setOnClickListener(v -> addMusicPlaylist());
            playlistChipsContainer.addView(addChip, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, heightPx));
        }
    }

    private void showPlaylistActions(final GBDeviceMusicPlaylist playlist) {
        if (playlist == null || playlist.getId() == 0) return;
        final List<VitaBridgeDialogs.ChoiceItem> items = Arrays.asList(
                new VitaBridgeDialogs.ChoiceItem(getString(R.string.music_rename_playlist), null),
                new VitaBridgeDialogs.ChoiceItem(getString(R.string.music_delete), null)
        );
        VitaBridgeDialogs.showActionList(
                this,
                playlist.getName(),
                items,
                getString(R.string.cancel),
                index -> {
                    if (index == 0) {
                        renameMusicPlaylist(playlist);
                    } else if (index == 1) {
                        deleteMusicPlaylist(playlist);
                    }
                    return kotlin.Unit.INSTANCE;
                }
        );
    }

    private void initPlaylists() {
        playlists.clear();
        playlists.add(new GBDeviceMusicPlaylist(0,this.getString(R.string.music_all_songs),null));
    }

    @Override
    public void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_MUSIC_DATA);
        filter.addAction(ACTION_MUSIC_UPDATE);

        LocalBroadcastManager.getInstance(this).registerReceiver(mReceiver, filter);

        wifiSessionScreen.runWhenReady(() -> {
            loadTimedOut = false;
            if (emptyCard != null) emptyCard.setVisibility(View.GONE);
            startLoading(VitaBridgeUiMode.isEnabled() ? 8000 : 0);
            GBApplication.deviceService(mGBDevice).onMusicListReq();
        }, this::finish);
    }

    @Override
    public void onStop() {
        loadingTimeout.removeCallbacks(loadingRunnable);
        LocalBroadcastManager.getInstance(this).unregisterReceiver(mReceiver);
        super.onStop();
    }

    ActivityResultLauncher<Intent> openAudioActivityResultLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            new ActivityResultCallback<ActivityResult>() {
                @Override
                public void onActivityResult(ActivityResult result) {
                    wifiSessionScreen.releasePickerHold();
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        Intent startIntent = new Intent(MusicManagerActivity.this, FwAppInstallerActivity.class);
                        startIntent.putExtra(GBDevice.EXTRA_DEVICE, mGBDevice);
                        startIntent.setAction(Intent.ACTION_VIEW);
                        startIntent.setDataAndType(result.getData().getData(), null);
                        startActivity(startIntent);
                    }
                }
            });


    public boolean openPopupMenu(View view, GBDeviceMusic music) {
        PopupMenu popupMenu = new PopupMenu(this, view);
        popupMenu.getMenuInflater().inflate(R.menu.musicmanager_context, popupMenu.getMenu());
        Menu menu = popupMenu.getMenu();

        if (playlists.size() <= 1) {
            menu.removeItem(R.id.musicmanager_add_to_playlist);
        }

        GBDeviceMusicPlaylist current = (GBDeviceMusicPlaylist) playlistsSpinner.getSelectedItem();
        if (current.getId() == 0) {
            menu.removeItem(R.id.musicmanager_delete_from_playlist);
        } else {
            menu.removeItem(R.id.musicmanager_delete);
        }
        if (!deleteSupported) {
            menu.removeItem(R.id.musicmanager_delete);
        }
        if (menu.size() == 0) {
            return false;
        }

        popupMenu.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
                                                 @Override
                                                 public boolean onMenuItemClick(MenuItem item) {
                                                     return onPopupItemSelected(item, music);
                                                 }
                                             }
        );

        popupMenu.show();
        return true;
    }

    private boolean onPopupItemSelected(final MenuItem item, final GBDeviceMusic music) {
        final int itemId = item.getItemId();
        if (itemId == R.id.musicmanager_delete || itemId == R.id.musicmanager_delete_from_playlist) {
            deleteMusicConfirm(music);
            return true;
        } else if (itemId == R.id.musicmanager_add_to_playlist) {
            ArrayList<Integer> list = new ArrayList<>();
            list.add(music.getId());
            addMusicSongToPlaylist(list);
            return true;
        }
        return false;
    }

    private void deleteMusicConfirm(final GBDeviceMusic music) {
        ArrayList<Integer> list = new ArrayList<>();
        list.add(music.getId());
        if (VitaBridgeUiMode.isEnabled()) {
            VitaBridgeDialogs.showConfirmAction(
                    this,
                    getString(R.string.delete),
                    getString(R.string.music_delete_confirm_description, music.getTitle()),
                    getString(R.string.delete),
                    true,
                    () -> deleteMusicFromDevice((GBDeviceMusicPlaylist) playlistsSpinner.getSelectedItem(), list)
            );
            return;
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete)
                .setMessage(this.getString(R.string.music_delete_confirm_description, music.getTitle()))
                .setIcon(R.drawable.ic_warning)
                .setPositiveButton(android.R.string.yes, (dialog, whichButton) -> {
                    deleteMusicFromDevice((GBDeviceMusicPlaylist) playlistsSpinner.getSelectedItem(), list);
                })
                .setNegativeButton(android.R.string.no, null)
                .show();
    }

    private void deleteMusicMultipleConfirm(final ArrayList<Integer> list) {
        if (VitaBridgeUiMode.isEnabled()) {
            VitaBridgeDialogs.showConfirmAction(
                    this,
                    getString(R.string.delete),
                    getString(R.string.music_delete_multiple_confirm_description, list.size()),
                    getString(R.string.delete),
                    true,
                    () -> deleteMusicFromDevice((GBDeviceMusicPlaylist) playlistsSpinner.getSelectedItem(), list)
            );
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete)
                .setMessage(this.getString(R.string.music_delete_multiple_confirm_description, list.size()))
                .setIcon(R.drawable.ic_warning)
                .setPositiveButton(android.R.string.yes, (dialog, whichButton) -> {
                    deleteMusicFromDevice((GBDeviceMusicPlaylist) playlistsSpinner.getSelectedItem(), list);
                })
                .setNegativeButton(android.R.string.no, null)
                .show();
    }

    private void addPlaylistToDevice(final String playlistName) {
        startLoading();
        GBApplication.deviceService(mGBDevice).onMusicOperation(0, -1, playlistName, null);
    }

    private void deletePlaylistFromDevice(final GBDeviceMusicPlaylist playlist) {
        startLoading();
        GBApplication.deviceService(mGBDevice).onMusicOperation(1, playlist.getId(), null, null);
    }

    private void renamePlaylistOnDevice(final GBDeviceMusicPlaylist playlist, String newPlaylistName) {
        startLoading();
        GBApplication.deviceService(mGBDevice).onMusicOperation(2, playlist.getId(), newPlaylistName, null);
    }

    private void addMusicToDevicePlaylist(GBDeviceMusicPlaylist playlist, final ArrayList<Integer> list) {
        startLoading();
        GBApplication.deviceService(mGBDevice).onMusicOperation(3, playlist.getId(), null, list);
    }

    private void deleteMusicFromDevice(GBDeviceMusicPlaylist playlist, final ArrayList<Integer> list) {
        startLoading();
        GBApplication.deviceService(mGBDevice).onMusicOperation(4, playlist.getId(), null, list);
    }

    private void addMusicPlaylist() {
        if (VitaBridgeUiMode.isEnabled()) {
            VitaBridgeDialogs.showTextInputAction(
                    this,
                    getString(R.string.music_new_playlist),
                    "",
                    null,
                    getString(android.R.string.ok),
                    false,
                    playlistName -> {
                        if (!playlistName.trim().isEmpty()) {
                            addPlaylistToDevice(playlistName.trim());
                        }
                    }
            );
            return;
        }
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);

        FrameLayout container = new FrameLayout(this);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = getResources().getDimensionPixelSize(R.dimen.dialog_margin);
        params.rightMargin = getResources().getDimensionPixelSize(R.dimen.dialog_margin);
        input.setLayoutParams(params);
        container.addView(input);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.music_new_playlist)
                .setView(container)
                .setPositiveButton(android.R.string.ok, (dialog, whichButton) -> {
                    String playlistName = input.getText().toString();
                    if(!playlistName.isEmpty()) {
                        addPlaylistToDevice(playlistName);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void renameMusicPlaylist(GBDeviceMusicPlaylist playlist) {
        if(playlist.getId() == 0)
            return;
        if (VitaBridgeUiMode.isEnabled()) {
            VitaBridgeDialogs.showTextInputAction(
                    this,
                    getString(R.string.music_rename_playlist),
                    playlist.getName(),
                    null,
                    getString(R.string.save),
                    false,
                    playlistName -> {
                        if (!playlistName.trim().isEmpty()) {
                            renamePlaylistOnDevice(playlist, playlistName.trim());
                        }
                    }
            );
            return;
        }
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(playlist.getName());

        FrameLayout container = new FrameLayout(this);
        FrameLayout.LayoutParams params = new  FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = getResources().getDimensionPixelSize(R.dimen.dialog_margin);
        params.rightMargin = getResources().getDimensionPixelSize(R.dimen.dialog_margin);
        input.setLayoutParams(params);
        container.addView(input);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.music_rename_playlist)
                .setView(container)
                .setPositiveButton(android.R.string.ok, (dialog, whichButton) -> {
                    String playlistName = input.getText().toString();
                    if(!playlistName.isEmpty()) {
                        renamePlaylistOnDevice(playlist, playlistName);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void deleteMusicPlaylist(GBDeviceMusicPlaylist playlist) {
        if(playlist.getId() == 0)
            return;
        if (VitaBridgeUiMode.isEnabled()) {
            VitaBridgeDialogs.showConfirmAction(
                    this,
                    getString(R.string.delete),
                    getString(R.string.music_delete_confirm_description, playlist.getName()),
                    getString(R.string.delete),
                    true,
                    () -> deletePlaylistFromDevice(playlist)
            );
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete)
                .setMessage(this.getString(R.string.music_delete_confirm_description, playlist.getName()))
                .setIcon(R.drawable.ic_warning)
                .setPositiveButton(android.R.string.yes, (dialog, whichButton) -> {
                    deletePlaylistFromDevice(playlist);
                })
                .setNegativeButton(android.R.string.no, null)
                .show();
    }

    private void addMusicSongToPlaylist(final ArrayList<Integer> list) {
        List<GBDeviceMusicPlaylist> dialogPlaylists = new ArrayList<>();
        for (GBDeviceMusicPlaylist playlist : playlists) {
            if (playlist.getId() != 0) {
                dialogPlaylists.add(playlist);
            }
        }
        if (VitaBridgeUiMode.isEnabled()) {
            if (dialogPlaylists.isEmpty()) return;
            List<VitaBridgeDialogs.ChoiceItem> items = new ArrayList<>();
            for (GBDeviceMusicPlaylist pl : dialogPlaylists) {
                items.add(new VitaBridgeDialogs.ChoiceItem(pl.getName(), null));
            }
            VitaBridgeDialogs.showSingleChoice(
                    this,
                    getString(R.string.music_add_to_playlist),
                    items,
                    -1,
                    null,
                    getString(android.R.string.cancel),
                    null,
                    index -> {
                        if (index >= 0 && index < dialogPlaylists.size()) {
                            addMusicToDevicePlaylist(dialogPlaylists.get(index), list);
                        }
                        return kotlin.Unit.INSTANCE;
                    }
            );
            return;
        }
        final Spinner dPlaylists = new Spinner(this);

        ArrayAdapter<GBDeviceMusicPlaylist> dialogPlaylistAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, dialogPlaylists);
        dialogPlaylistAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        dPlaylists.setAdapter(dialogPlaylistAdapter);

        FrameLayout container = new FrameLayout(this);
        FrameLayout.LayoutParams params = new  FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = getResources().getDimensionPixelSize(R.dimen.dialog_margin);
        params.rightMargin = getResources().getDimensionPixelSize(R.dimen.dialog_margin);
        dPlaylists.setLayoutParams(params);
        container.addView(dPlaylists);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.music_add_to_playlist)
                .setView(container)
                .setPositiveButton(android.R.string.ok, (dialog, whichButton) -> {
                    GBDeviceMusicPlaylist playlist = (GBDeviceMusicPlaylist) dPlaylists.getSelectedItem();
                    addMusicToDevicePlaylist(playlist, list);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void startSyncFromDevice(Intent intent) {
        String info = intent.getStringExtra("deviceInfo");
        if (!TextUtils.isEmpty(info)) {
            musicDeviceInfo.setText(info);
        } else {
            musicDeviceInfo.setVisibility(View.GONE);
        }

        maxMusicCount = intent.getIntExtra("maxMusicCount", 0);
        maxPlaylistCount = intent.getIntExtra("maxPlaylistCount", 0);
        deleteSupported = intent.getBooleanExtra("deleteSupported", true);
        final String[] mimeTypes = intent.getStringArrayExtra("uploadMimeTypes");
        if (mimeTypes != null && mimeTypes.length > 0) {
            uploadMimeTypes = mimeTypes;
        }

        // Hide playlist if device does not support it.
        playlistSpinnerLayout.setVisibility(maxPlaylistCount>0?View.VISIBLE:View.GONE);

        allMusic.clear();
        musicList.clear();
        initPlaylists();
    }

    private void musicListFromDevice(Intent intent) {
        ArrayList<GBDeviceMusic> list = (ArrayList<GBDeviceMusic>) intent.getSerializableExtra("musicList");
        if (list != null && !list.isEmpty()) {
            allMusic.addAll(list);
        }

        ArrayList<GBDeviceMusicPlaylist> devicePlaylist = (ArrayList<GBDeviceMusicPlaylist>) intent.getSerializableExtra("musicPlaylist");
        if (devicePlaylist != null && !devicePlaylist.isEmpty()) {
            playlists.addAll(devicePlaylist);
            playlistAdapter.notifyDataSetChanged();
        }
    }

    private void musicOperationResponse(Intent intent) {
        int operation = intent.getIntExtra("operation", -1);
        if (operation == 0) {
            int playlistIndex = intent.getIntExtra("playlistIndex", -1);
            String playlistName = intent.getStringExtra("playlistName");

            if (playlistIndex != -1 && playlistName != null) {
                playlists.add(new GBDeviceMusicPlaylist(playlistIndex, playlistName, new ArrayList<>()));
                playlistAdapter.notifyDataSetChanged();
            }
        } else if (operation == 1) {
            int playlistIndex = intent.getIntExtra("playlistIndex", -1);
            if (playlistIndex != -1) {
                for (Iterator<GBDeviceMusicPlaylist> iterator = playlists.iterator(); iterator.hasNext(); ) {
                    GBDeviceMusicPlaylist playlist = iterator.next();
                    if (playlist.getId() == playlistIndex) {
                        iterator.remove();
                    }
                }
                playlistAdapter.notifyDataSetChanged();
            }
        } else if (operation == 2) {
            int playlistIndex = intent.getIntExtra("playlistIndex", -1);
            String playlistName = intent.getStringExtra("playlistName");
            if (playlistIndex != -1 && playlistName != null) {
                for (GBDeviceMusicPlaylist playlist : playlists) {
                    if (playlist.getId() == playlistIndex) {
                        playlist.setName(playlistName);
                        break;
                    }
                }
                playlistAdapter.notifyDataSetChanged();
            }
        } else if (operation == 3) {
            int playlistIndex = intent.getIntExtra("playlistIndex", -1);
            ArrayList<Integer> ids = (ArrayList<Integer>) intent.getSerializableExtra("musicIds");
            if (playlistIndex != -1 && ids != null && !ids.isEmpty()) {
                for (GBDeviceMusicPlaylist playlist : playlists) {
                    if (playlist.getId() == playlistIndex) {
                        ArrayList<Integer> currentList = playlist.getMusicIds();
                        for (Integer id : ids) {
                            if (!currentList.contains(id))
                                currentList.add(id);
                        }
                        playlist.setMusicIds(currentList);
                        break;
                    }
                }
                playlistAdapter.notifyDataSetChanged();
                updateCurrentMusicList();
            }

        } else if (operation == 4) {
            ArrayList<Integer> ids = (ArrayList<Integer>) intent.getSerializableExtra("musicIds");
            int playlistIndex = intent.getIntExtra("playlistIndex", 0);
            if (ids != null && !ids.isEmpty()) {
                if (playlistIndex == 0) {
                    for (Iterator<GBDeviceMusic> iterator = musicList.iterator(); iterator.hasNext(); ) {
                        GBDeviceMusic music = iterator.next();
                        if (ids.contains(music.getId())) {
                            iterator.remove();
                        }
                    }
                    for (Iterator<GBDeviceMusic> iterator = allMusic.iterator(); iterator.hasNext(); ) {
                        GBDeviceMusic music = iterator.next();
                        if (ids.contains(music.getId())) {
                            iterator.remove();
                        }
                    }
                } else {
                    for (GBDeviceMusicPlaylist playlist : playlists) {
                        if (playlist.getId() == playlistIndex) {
                            ArrayList<Integer> currentList = playlist.getMusicIds();
                            for (Integer id : ids) {
                                currentList.remove(id);
                            }
                            playlist.setMusicIds(currentList);
                            break;
                        }
                    }
                }
                playlistAdapter.notifyDataSetChanged();
                updateCurrentMusicList();
            }
        }
    }

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            switch (action) {
                case ACTION_MUSIC_DATA: {
                    if (!intent.hasExtra("type"))
                        break;
                    int type = intent.getIntExtra("type", -1);

                    LOG.info("UPDATE type: {}", type);
                    if (type == 1) {
                        startSyncFromDevice(intent);
                    } else if (type == 2) {
                        LOG.info("got music list or playlist from device");
                        musicListFromDevice(intent);
                    } else if (type == 10) {
                        stopLoading();
                        updateCurrentMusicList();
                    }
                    break;
                }
                case ACTION_MUSIC_UPDATE: {
                    boolean success = intent.getBooleanExtra("success", false);
                    if (intent.hasExtra("operation") && success) {
                        musicOperationResponse(intent);
                    }
                    stopLoading();
                    break;
                }
            }
        }
    };


}
