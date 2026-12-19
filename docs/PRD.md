# PRD: Self-narrating PowerPoint generator

Dec 18, 2026 · @Mukilan

## Summary

The app turns a spoken or typed topic, or an existing PPT, into an editable PowerPoint file narrated in the user’s own cloned voice. Each slide advances by itself when its narration ends.

**Problem.** Teachers who need narrated slides must use separate tools to write content, record or synthesise speech, insert audio and set slide timings. Every content change means redoing the timings.

**Gap.** The parts exist, but separately. ElevenLabs offers voice cloning [only from its paid Starter tier](https://elevenlabs.io/docs/overview/administration/billing). Open models such as [Chatterbox](https://www.resemble.ai/learn/models/chatterbox) clone voices for free but output only audio. An initial search found no free tool that covers the whole workflow; a fuller survey is still needed.

## Goals and success measures

Version 1 succeeds if a teacher can go from topic to a self-playing .pptx without setting a single timing by hand. The targets below are proposals to confirm with the professor.

| Goal | Measure | Proposed target |
| --- | --- | --- |
| Narration never gets cut off | Slides that advance before audio ends | 0 |
| No long silences | Gap between audio end and slide change | Under 1.5 s |
| Voice sounds like the user | Average listener similarity rating, 1 to 5 | 3.5 or higher |
| Narration is clear | Average listener clarity rating, 1 to 5 | 4 or higher |
| Saves effort | User’s active time on a 10-slide deck, against the manual method | At least 50% less |
| Free to use | Paid services required | 0 |

**Not in version 1:** talking avatars, live presenting, real-time voice conversion, multi-user editing, a mobile app, and Google Slides or Keynote export.

## Users and main flows

The primary user is a teacher making recorded lessons. Students preparing presentations are the second group.

**Flow A: start from a topic**

1. Speak or type the topic, audience, language and number of slides.
2. Review and edit the generated slides and scripts.
3. Record a voice sample and give consent, or choose a saved voice.
4. Preview the narration and regenerate any slide that sounds wrong.
5. Download the .pptx.

**Flow B: start from an existing PPT**

1. Upload the .pptx.
2. Choose the script source: existing speaker notes or scripts generated from the slide text.
3. Continue from step 2 of Flow A. The original slide design stays unchanged.

## Functional requirements

The Must items form the smallest version worth demonstrating.

| ID | Requirement | Priority | Accepted when |
| --- | --- | --- | --- |
| F1 | Accept a typed topic, audience, language and slide count | Must | A valid form produces a draft deck |
| F2 | Accept a spoken topic and show the transcript for correction | Must | Nothing is generated until the user confirms the transcript |
| F3 | Accept an existing .pptx | Must | Slide design and order are unchanged in the output |
| F4 | Generate a title, bullets and script for each slide | Must | Every narrated slide has a non-empty script |
| F5 | Let the user edit slides and scripts before audio is made | Must | Edits appear in both the audio and the deck |
| F6 | Record or upload a voice sample with consent | Must | Cloning is blocked without recorded consent |
| F7 | Generate narration for each slide in the cloned voice | Must | One playable clip exists per narrated slide |
| F8 | Embed audio that starts automatically | Must | Audio plays offline without a click |
| F9 | Set each slide’s advance time from its audio length | Must | No clip is cut off in a full run |
| F10 | Export an editable .pptx | Must | PowerPoint opens it with no repair message |
| F11 | Preview and regenerate one slide | Must | Other slides’ audio is unchanged |
| F12 | Show progress and resume after a failure | Must | Finished slides are not generated again |
| F13 | Delete a voice and all files made from it | Must | The voice can no longer be selected |
| F14 | Offer a stock voice if cloning fails | Should | The user can still finish the deck |
| F15 | Pronunciation list for names and technical terms | Should | A listed term is spoken as specified throughout |
| F16 | Export MP4 video | Could | Video matches the deck’s timing |
| F17 | Hindi and mixed Hindi-English narration | Could | It passes the same clarity test as English |

## System design

A job runs through six steps, and each slide’s script, audio and duration are saved separately. That lets one slide be regenerated, or a failed job resumed, without starting again.

*Diagram: Nothing is narrated until the user approves the script (generation pipeline · 6 steps plus voice setup)*

| Component | Choice | Notes |
| --- | --- | --- |
| Language | Python 3.11 | Gives access to every cloning model tested; no GPU needed |
| Interface | Gradio in the local browser | Available only on the same computer |
| Voice cloning | Chatterbox Turbo | MIT licence; adds an inaudible watermark |
| Fallback voice model | Chatterbox Nano | For slow or low-memory computers |
| Content and scripts | Gemma 4 E2B; Qwen3.5 2B as the lighter option | Run through llama.cpp; Apache 2.0 licence |
| Speech to text | Whisper base English | Spoken topics, consent check and skipped-word check |
| Voice match check | TitaNet speaker recognition | Scores each clip against the user’s recording |
| PPT creation | python-pptx plus direct XML edits | Autoplay, slide timing and notes |
| Slide images and MP4 | PowerPoint or LibreOffice, with FFmpeg | PowerPoint is used first when installed on Windows |
| Storage | Local project folders | Finished slides are kept, so a failed job can resume |

Each large model runs in its own process and closes before the next one starts. This keeps the app within 8 GB of memory.

### Timing rule

```latex
T_{advance} = T_{lead} + T_{audio} + T_{tail}
```

The lead is 0 s and the tail is 0.9 s. Measure the final encoded audio file, never estimate from word count. PowerPoint stores the advance time in milliseconds.

Slides without narration use a user-set duration, 5 s by default.

## Voice quality

**Voice model fixed on 18 December 2026: Chatterbox Turbo.** The user listened to a deck narrated in the cloned course voice and judged it close to ElevenLabs. Nano stays as the option for slow or low-memory computers.

| Setting | Fixed value |
| --- | --- |
| Package | chatterbox-tts 0.1.7, source commit ab55923 |
| Model revision | ResembleAI/chatterbox-turbo, 749d1c1 |
| Voice sample | The whole recording, 30 to 60 s recommended |
| Takes per sentence | 1, with automatic retries when words are wrong |
| Longest pause | 0.22 s |
| Gap after each slide’s audio | 0.9 s |

[ElevenLabs](https://elevenlabs.io/docs/eleven-creative/voices/voice-cloning) clones voices in two ways. Instant cloning uses 1 to 2 minutes of audio and trains no model. Professional cloning trains a model on 30 to 180 minutes of audio. This app works like instant cloning. Training a model for each user is not practical on a laptop without a GPU.

| Model | Voice match | Word errors | Seconds to make 1 s of audio |
| --- | --- | --- | --- |
| Chatterbox Turbo | 0.80 | 5% | 2.8 |
| Chatterbox Nano | 0.76 | 7% | 1.5 |
| Pocket TTS (int8) | 0.17 | 14% | 0.9 |

Measured on 18 December 2026 on a 2-core computer with 8 GB of memory and no GPU, using six voices and two passages each. Real recordings of one person in different styles scored 0.57 to 0.75. Different people scored 0.29 or less. The score measures speaker identity, not naturalness.

Four steps bring the result closer to the user’s voice:

- **Recording check:** reject samples that are too short or quiet, and warn about noise or distortion.
- **Pause limit:** shorten the long silences the model adds at commas and full stops.
- **Sentence check:** transcribe every sentence and retry when words are skipped or added.
- **Several takes:** optionally make up to three takes of each sentence and keep the closest.

**Acceptance test:** at least five listeners who know the speaker compare this app with an ElevenLabs clip of the same text, without knowing which is which.

## Edge cases

Three rules apply everywhere: never lose the user’s work, never change the original file, and say which slide failed and what to do next. Numeric limits are starting values to tune in testing.

### Topic and voice input

| ID | Edge case | Expected behaviour |
| --- | --- | --- |
| A1 | Topic is empty or only symbols | Block generation and ask for a topic |
| A2 | Topic is too broad, such as “Science” | Suggest narrower topics; let the user continue |
| A3 | Input is very long | Show the limit and ask which part to use; never cut silently |
| A4 | Slide count is 0, negative or above the limit | Accept 1 to 30 only |
| A5 | Slide count does not suit the content | Suggest a better count; do not pad with repeated slides |
| A6 | Microphone permission denied or no microphone | Explain the fix and offer typing or file upload |
| A7 | Recording is silent or mostly noise | Detect before transcription and ask to re-record |
| A8 | Accent or technical word is transcribed wrongly | Show an editable transcript before generation |
| A9 | Speaker mixes languages | Keep the transcript and ask for the output language |
| A10 | Several people speak | Warn the user and ask them to check the transcript |
| A11 | Recording is interrupted or the tab closes | Keep the captured audio where the browser allows; otherwise say it was lost |
| A12 | Request is harmful or disallowed | Refuse with a short reason |

### Uploaded PPT

| ID | Edge case | Expected behaviour |
| --- | --- | --- |
| B1 | File is old .ppt, .odp, PDF or Google Slides | Ask the user to save it as .pptx |
| B2 | Extension is .pptx but contents are not | Check the contents and reject |
| B3 | File is corrupt or password-protected | Reject with the specific reason; never ask for the password |
| B4 | File is too large or has too many slides | State the limit before processing |
| B5 | Archive expands to an unsafe size | Stop at a fixed uncompressed size |
| B6 | File contains macros (.pptm) | Reject in version 1; never run macros |
| B7 | Deck has zero slides | Reject and offer Flow A |
| B8 | Slide has only images or a scanned page | Mark “script needed”; do not invent a description |
| B9 | Slide has tables, charts, equations or SmartArt | Read what is available and flag the script for review |
| B10 | Some slides have notes and others do not | Use notes where present; generate the rest |
| B11 | Notes are private reminders, not a script | Show all notes for approval before narration |
| B12 | Slide is hidden | Skip by default, keep it hidden, and tell the user |
| B13 | Slide already has audio or video | Ask whether to keep, replace or skip narration |
| B14 | Slide has click-triggered animations | Warn that these need manual timing; preserve them |
| B15 | Slide already has a transition or timing | Keep the visual effect; replace only the advance time |
| B16 | Deck uses custom fonts or an unusual size | Preserve both; warn if preview fonts differ |
| B17 | Deck has sections, links or custom shows | Preserve them; warn that links can break playback order |
| B18 | Uploaded deck contains instructions aimed at the AI | Treat all slide text as content, never as commands |

### Content and scripts

| ID | Edge case | Expected behaviour |
| --- | --- | --- |
| C1 | Generated fact may be wrong | Label content as AI-generated and require review |
| C2 | Model invents a citation or statistic | Flag numbers and references for checking |
| C3 | Model returns broken or incomplete output | Validate, retry twice, then offer manual editing |
| C4 | Wrong number of slides returned | Generate missing slides or merge extras before review |
| C5 | Text overflows the slide | Shorten it or split the slide; never go below a readable font size |
| C6 | Script repeats the bullets word for word | Regenerate as an explanation |
| C7 | Script is empty | Block that slide or let the user mark it silent |
| C8 | Script is too long for one slide | Warn above 2 minutes and suggest splitting |
| C9 | Slides repeat each other or contradict | Highlight for review |
| C10 | User edits a slide but not its script | Flag the pair as possibly out of sync |
| C11 | User edits a script after audio exists | Mark audio outdated and block export until regenerated |
| C12 | User adds, deletes or reorders slides | Link audio by slide ID, never by position |

### Voice sample and consent

| ID | Edge case | Expected behaviour |
| --- | --- | --- |
| D1 | Consent is not given | Disable cloning; offer a stock voice |
| D2 | User uploads someone else’s or a celebrity’s voice | Require the speaker to read a random sentence live; reject a mismatch |
| D3 | Speaker withdraws consent | Delete the sample, voice data and stored clips; explain that downloaded files cannot be recalled |
| D4 | Speaker is under 18 | Do not allow cloning in version 1 |
| D5 | Sample is too short | Show the required length and ask for more |
| D6 | Sample is too long | Let the user choose a clean section |
| D7 | Background noise, music or echo | Run a quality check and give a specific tip |
| D8 | Clipped or very quiet audio | Ask to re-record and show the input level |
| D9 | More than one voice in the sample | Reject and ask for one speaker |
| D10 | Unsupported or damaged audio file | List accepted formats |
| D11 | Sample language differs from narration language | Warn about accent changes and require a preview |
| D12 | Clone does not sound like the user | Allow another sample or a stock voice |
| D13 | User’s voice differs due to a cold or whispering | Suggest recording again in a normal voice |

### Narration audio

| ID | Edge case | Expected behaviour |
| --- | --- | --- |
| E1 | Script exceeds the model’s input limit | Split at sentence ends and join with short pauses |
| E2 | Words are skipped, repeated or invented | Transcribe the clip, compare with the script, and retry on mismatch |
| E3 | Output is silent, noisy or far too long | Reject using loudness and duration checks; retry |
| E4 | Names and acronyms are mispronounced | Use the pronunciation list |
| E5 | Numbers, dates, units, ₹ or equations | Convert to spoken words before narration |
| E6 | URLs, emojis, code or markdown symbols | Remove or rewrite; show the spoken version |
| E7 | Hindi-English mixed sentence | Mark experimental; require a preview |
| E8 | Volume or speed varies between slides | Normalise loudness and flag unusual speaking rates |
| E9 | Audible joins between chunks | Trim silence and apply a short fade |
| E10 | GPU missing or out of memory | Fall back to CPU or smaller chunks; update the time estimate |
| E11 | One slide keeps failing | Keep the others; offer retry, stock voice or silent |
| E12 | Model download fails or disk is full | Check space first and allow the download to resume |

### Embedding and automatic slide change

| ID | Edge case | Expected behaviour |
| --- | --- | --- |
| P1 | Slide advances before audio ends | Use measured length plus the tail; check every slide before export |
| P2 | Compressed file’s reported length is wrong | Decode the final clip to measure it |
| P3 | Audio does not autoplay | Set an automatic start; test in PowerPoint itself |
| P4 | Audio continues onto the next slide | Limit playback to one slide |
| P5 | Viewer clicks early | Disable advance on click by default; offer a setting |
| P6 | Viewer goes back or jumps to a slide | Restart that slide’s audio from the beginning |
| P7 | Viewer pauses the show | Test audio and timer together; document PowerPoint’s behaviour |
| P8 | Slide has no narration | Use the silent-slide duration |
| P9 | Animations run longer than narration | Use the longer duration where it can be read; otherwise warn |
| P10 | Embedded video runs longer than narration | Use the longer duration and warn about overlapping sound |
| P11 | Transition effect covers the first words | Add the transition time to the lead |
| P12 | Last slide ends | Stay on the last slide or end the show, as the user chooses |
| P13 | “Use Timings” is off in the deck | Turn it on in the exported copy |
| P14 | Looping or kiosk mode is on | Ask whether to keep it |
| P15 | Speaker icon covers content | Place it off the visible area or hide it during the show |
| P16 | Same deck is processed twice | Replace audio added by the app; never stack two clips |

### Export and playback

| ID | Edge case | Expected behaviour |
| --- | --- | --- |
| G1 | PowerPoint asks to repair the file | Treat as a release blocker; validate the file structure |
| G2 | File opens in Protected View | Tell the user to choose Enable Editing if media does not play |
| G3 | Deck opens in LibreOffice, Keynote, Google Slides, web or mobile | State that timing is not guaranteed; list tested versions |
| G4 | Older PowerPoint cannot play the audio format | Use a widely supported format and test the oldest target version |
| G5 | File is too large to email | Show the size and offer lower audio quality |
| G6 | File is moved to another computer | Embed audio, never link to a local path |
| G7 | File name has unsafe characters or already exists | Clean the name and add a number |
| G8 | Output file is open or folder is read-only | Save under a new name or ask for another folder |
| G9 | User exports to PDF | Explain that audio and timing are not included |

### System, jobs and security

| ID | Edge case | Expected behaviour |
| --- | --- | --- |
| H1 | Internet drops | Continue local steps; retry network steps and save progress |
| H2 | Browser refreshes or app crashes | Resume from the last finished slide |
| H3 | User clicks Generate twice | Run one job only |
| H4 | User cancels | Stop after the current operation and keep finished slides |
| H5 | Two jobs need the GPU | Queue them and show the position |
| H6 | Job runs past the time limit | Stop the stuck slide and offer a retry |
| H7 | Two tabs edit the same project | Detect the conflict; never overwrite silently |
| H8 | User requests another user’s file | Deny access and use unguessable file IDs |
| H9 | Temporary files build up | Delete on a schedule |
| H10 | Model update changes the voice | Fix the model version per project |
| H11 | Free hosting sleeps or hits its quota | Save the job and show when to retry |

## Quality, consent and privacy

A cloned voice can be used to impersonate someone, so consent is a core feature, not a settings page.

- **Consent:** store who consented, when, and to which use. Verify with a live random sentence.
- **Privacy:** process voice samples locally by default. Say clearly if any step sends data elsewhere.
- **Retention:** delete raw samples after 30 days unless the user keeps the voice. Delete on request at any time.
- **Disclosure:** add “AI-generated narration” to the deck, and keep any watermark the voice model provides.
- **Performance:** measure the time for a 10-slide deck on the actual hardware before setting a target.
- **Reliability:** one failed slide must never lose the others.
- **Accessibility:** keep the full script in speaker notes, and support keyboard use.
- **Compatibility:** test desktop PowerPoint on Windows first, then Mac.
- **Licensing:** record the licence of every model’s code and weights. They can differ.

## Build and test plan

Build the riskiest part first: a .pptx whose audio autoplays and whose slides advance correctly. The durations assume one or two students and should be adjusted to the deadline.

1. **Timing proof, week 1.** Put three ready-made clips in a three-slide deck. Continue only if it plays through in PowerPoint with no clicks.
2. **Voice proof, week 2.** Clone one consented voice and measure quality and speed.
3. **Flow B, weeks 3 to 4.** Turn an uploaded deck with notes into a narrated deck.
4. **Flow A, weeks 5 to 6.** Add topic input, content generation and review.
5. **Edge cases, week 7.** Add resume, validation, deletion and error messages.
6. **Evaluation, week 8.** Run user tests and write up results.

### Tests

| Test | Method | Pass mark |
| --- | --- | --- |
| Timing | Play 10 varied decks from start to finish | No clipped narration |
| File validity | Open every output in PowerPoint | No repair messages |
| Script match | Transcribe clips and compare with scripts | 95% of words match |
| Voice quality | At least 10 listeners rate blind samples | Meets the success measures |
| Time saved | At least 5 users make a deck both ways | 50% less active time |
| Edge cases | Run each edge case above as a test | All release blockers pass |

**Release blockers:** B3, B18, C11, C12, D1 to D4, E2, P1 to P4, G1, G6, H2 and H8.

### Main risks

| Risk | Response |
| --- | --- |
| Autoplay or timing fails in some PowerPoint versions | Prove it in week 1; add MP4 export as a fallback |
| No GPU is available | Use a smaller model, shorter decks or a free notebook service |
| Hindi or accented speech is weak | Launch in English; test Hindi separately |
| Voice is misused | Live consent check, disclosure and deletion |

## Questions for the professor

- [ ] What computer will be used for the demo? It needs at least 8 GB of memory.
- [ ] Does the speaker agree to their voice being cloned with Chatterbox? The recording mentions only ElevenLabs.
- [ ] Is this a prototype for one user or a hosted app for many?
- [ ] What is the deadline, and how will the project be graded?
- [ ] Does the institution require ethics approval for collecting voice samples?

**Decided:** Chatterbox Turbo is the voice model, English comes first, everything runs locally, and both spoken topics and existing PPT files are supported.
