var AiChatbot = (function() {
  var STREAM_WORD_MS = 28;
  var STREAM_MAX_MS = 1200;
  var STREAM_FADE_MS = 300;
  var EXPAND_MS = 200;
  var COPIED_FEEDBACK_MS = 1500;

  /* a word with the spaces and line breaks after it, or the spaces before the first word;
     no character is left out, so the matches joined together are the original text */
  var WORD_WITH_SPACES = /\S+\s*|\s+/g;

  var TIME_FORMAT = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit' });
  var FULL_TIME_FORMAT = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

  /* an ajax update replaces these elements, so look them up on each call and never keep them */
  function findParts(clientId) {
    var root = document.getElementById(clientId);
    return root && {
      root: root,
      input: root.querySelector('.chatbot-input'),
      send: root.querySelector('.chatbot-send'),
      thinking: root.querySelector('.chatbot-thinking'),
      requestError: root.querySelector('.chatbot-request-error'),
      scroll: root.querySelector('.chatbot-scroll'),
      /* only present when the chatbot accepts uploads */
      fileInput: root.querySelector('.chatbot-upload input[type="file"]')
    };
  }

  /* turns a function of the parts into a callback for Chatbot.xhtml, which only knows the client id */
  function withChat(handler) {
    return function(clientId, args) {
      var chat = findParts(clientId);
      return chat && handler(chat, args);
    };
  }

  /* called by Chatbot.xhtml on every render; safe to call repeatedly */
  function init(chat) {
    setHeight(chat);
    autoGrow(chat.input);
    updateSendButton(chat);
    refreshThread(chat);
    enableFileDrop(chat);
    enableFileDetails(chat);
  }

  function setHeight(chat) {
    chat.root.style.minHeight = chat.root.getAttribute('data-min-height');
    chat.root.style.maxHeight = chat.root.getAttribute('data-max-height');
  }

  /* calls a p:remoteCommand of Chatbot.xhtml, e.g. invoiceChat_getAnswer; one that is not rendered does nothing */
  function runCommand(chat, name, params) {
    window[chat.root.getAttribute('data-chatbot') + '_' + name]?.(params);
  }

  /* request flow */

  function afterSend(chat, args) {
    // rejected as blank, or the request failed and args is undefined: keep the text in the input
    if (args?.accepted !== true) {
      refreshThread(chat);
      chat.input.focus();
      resumeReading(chat, args);
      return;
    }
    clearInput(chat);
    popLatestUserMessage(chat);
    waitForAnswer(chat);
  }

  /* only the newest: every update renders the whole thread again */
  function popLatestUserMessage(chat) {
    $(chat.root).find('.chatbot-message-user').last().addClass('chatbot-message-pop');
  }

  function waitForAnswer(chat) {
    chat.requestError.hidden = true;
    setAnswering(chat, true);
    refreshThread(chat);
    runCommand(chat, 'getAnswer');
  }

  function afterAnswer(chat, args) {
    // before setAnswering, which updates the send button
    if (args?.blockedQuestion && !chat.input.value.trim()) {
      chat.input.value = args.blockedQuestion;
    }
    setAnswering(chat, false);
    autoGrow(chat.input);
    refreshThread(chat);
    if (args?.extracted === true) {
      runCommand(chat, 'showExtracted');
    }
    if (args?.nextFilePending === true) {
      waitForAnswer(chat);
      return;
    }
    // args is undefined when the request failed; Retry then goes on reading
    if (args) {
      setReadingFiles(chat, false);
    }
    typeOutNewAnswer(chat);
    chat.input.focus();
  }

  function requestFailed(chat, request) {
    chat.requestError.hidden = false;
    chat.requestError.setAttribute('data-failed-request', request);
  }

  function retryRequest(chat) {
    var sendFailed = chat.requestError.getAttribute('data-failed-request') === 'send';
    // Send is disabled when the text was cleared
    if (sendFailed && !chat.send.disabled) {
      chat.send.click();
    } else {
      waitForAnswer(chat);
    }
  }

  function afterRetry(chat) {
    waitForAnswer(chat);
  }

  /* busy state */

  function setAnswering(chat, answering) {
    chat.root.classList.toggle('chatbot-answering', answering);
    chat.thinking.hidden = !answering;
    chat.input.disabled = answering;
    lockWhileBusy(chat);
  }

  function setUploading(chat, uploading) {
    chat.root.classList.toggle('chatbot-uploading', uploading);
    lockWhileBusy(chat);
  }

  /* busy: an answer or an upload is on its way. All requests change the same conversation on the server, and an
     upload does not wait in the queue of the other requests, so nothing else may be sent until it is back */
  function lockWhileBusy(chat) {
    var classes = chat.root.classList;
    var busy = classes.contains('chatbot-answering') || classes.contains('chatbot-uploading');
    classes.toggle('chatbot-busy', busy);
    chat.root.querySelectorAll('.chatbot-attach, .chatbot-attachments button, .chatbot-retry').forEach(function(button) {
      button.disabled = busy;
      button.classList.toggle('ui-state-disabled', busy && button.classList.contains('ui-button'));
    });
    updateSendButton(chat);
  }

  function isBusy(chat) {
    return chat.root.classList.contains('chatbot-busy');
  }

  /* message box */

  function handleKeyDown(event, clientId) {
    if (event.key !== 'Enter' || event.shiftKey || event.isComposing) { return; }
    // Enter sends; it must never submit the host form
    event.preventDefault();
    var chat = findParts(clientId);
    if (chat && !chat.send.disabled) { chat.send.click(); }
  }

  function handleInput(event, clientId) {
    autoGrow(event.target);
    var chat = findParts(clientId);
    if (chat) { updateSendButton(chat); }
  }

  function autoGrow(input) {
    var box = input.closest('.chatbot-box');
    var heightBefore = box.offsetHeight;
    var wasExpanded = box.classList.contains('chatbot-box-expanded');
    input.style.height = 'auto';
    var expanded = input.value.length > 0
      && (wasExpanded || input.value.includes('\n') || input.scrollHeight > singleLineHeight(input));
    box.classList.toggle('chatbot-box-expanded', expanded);
    // without flex-1 the input fills the first line, and the hint and the send button wrap below it
    input.classList.toggle('flex-1', !expanded);
    input.style.height = input.scrollHeight + 'px';
    if (expanded !== wasExpanded) {
      animateHeight(box, heightBefore);
    }
  }

  function animateHeight(element, from) {
    var to = element.offsetHeight;
    if (from === to || reducedMotion() || !element.animate) { return; }
    element.animate([{ height: from + 'px' }, { height: to + 'px' }],
      { duration: EXPAND_MS, easing: 'cubic-bezier(0.2, 0, 0, 1)' });
  }

  function singleLineHeight(input) {
    var style = getComputedStyle(input);
    return parseFloat(style.lineHeight) + parseFloat(style.paddingTop) + parseFloat(style.paddingBottom) + 1;
  }

  function clearInput(chat) {
    chat.input.value = '';
    autoGrow(chat.input);
  }

  function updateSendButton(chat) {
    var enabled = !isBusy(chat) && chat.input.value.trim().length > 0;
    chat.send.disabled = !enabled;
    chat.send.classList.toggle('ui-state-disabled', !enabled);
  }

  function reducedMotion() {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  }

  /* file upload */

  function pickFiles(chat) {
    if (!isBusy(chat)) { chat.fileInput?.click(); }
  }

  function uploadStarted(chat) {
    setUploading(chat, true);
  }

  function afterUpload(chat) {
    setUploading(chat, false);
    // the attached files took room from the thread
    scrollToBottom(chat);
  }

  function readFile(chat, fileId) {
    runReadCommand(chat, 'readFile', [{ name: 'fileId', value: fileId }]);
  }

  function readAllFiles(chat) {
    runReadCommand(chat, 'readAllFiles');
  }

  function setReadingFiles(chat, reading) {
    chat.root.classList.toggle('chatbot-reading-files', reading);
  }

  function runReadCommand(chat, command, params) {
    if (isBusy(chat)) { return; }
    // busy at once, so that no second file is sent
    chat.requestError.hidden = true;
    setReadingFiles(chat, true);
    setAnswering(chat, true);
    runCommand(chat, command, params);
  }

  function afterReadFile(chat, args) {
    // the file is no longer attached, or the request failed
    if (args?.accepted !== true) {
      setReadingFiles(chat, false);
      setAnswering(chat, false);
      refreshThread(chat);
      resumeReading(chat, args);
      return;
    }
    popLatestUserMessage(chat);
    waitForAnswer(chat);
  }

  /* a lost connection stops the reading, and the server refuses everything else until the files are read */
  function resumeReading(chat, args) {
    if (args?.accepted === false) { waitForAnswer(chat); }
  }

  function removeFile(chat, fileId) {
    if (isBusy(chat)) { return; }
    runCommand(chat, 'removeFile', [{ name: 'fileId', value: fileId }]);
  }

  function toggleMoreFiles(button) {
    var open = button.closest('.chatbot-file-cards').classList.toggle('chatbot-file-cards-open');
    button.setAttribute('aria-expanded', String(open));
  }

  /* drag and drop: files dropped on a chatbot are attached */

  /* once per root: ajax updates replace only its parts */
  function enableFileDrop(chat) {
    var dropTarget = chat.root.querySelector('.chatbot-drop');
    if (!dropTarget || chat.root.hasAttribute('data-file-drop-enabled')) { return; }
    chat.root.setAttribute('data-file-drop-enabled', 'true');

    // a drag enters the next element before it leaves the last one
    var lastEntered;
    chat.root.addEventListener('dragenter', function(event) {
      if (!isFileDrag(event)) { return; }
      event.preventDefault();
      lastEntered = event.target;
      showDropTarget(chat, true);
    });
    chat.root.addEventListener('dragleave', function(event) {
      if (event.target === lastEntered) { showDropTarget(chat, false); }
    });
    dropTarget.addEventListener('dragover', function(event) {
      if (!isFileDrag(event)) { return; }
      event.preventDefault();
      event.dataTransfer.dropEffect = isBusy(chat) ? 'none' : 'copy';
    });
    dropTarget.addEventListener('drop', function(event) {
      if (!isFileDrag(event)) { return; }
      event.preventDefault();
      showDropTarget(chat, false);
      if (!isBusy(chat)) {
        // ajax updates may have replaced the file input
        uploadDroppedFiles(findParts(chat.root.id), event.dataTransfer.files);
      }
    });
  }

  function isFileDrag(event) {
    return event.dataTransfer?.types.includes('Files');
  }

  function showDropTarget(chat, shown) {
    chat.root.classList.toggle('chatbot-dragging', shown);
  }

  /* uploads like a choice in the file dialog */
  function uploadDroppedFiles(chat, files) {
    if (!files || files.length === 0) { return; }
    chat.fileInput.files = files;
    chat.fileInput.dispatchEvent(new Event('change', { bubbles: true }));
  }

  /* file details */

  /* per chatbot: the card to focus again on close */
  var fileOpeners = {};

  function openFile(chat, fileId, card) {
    if (isBusy(chat)) { return; }
    fileOpeners[chat.root.id] = card;
    runCommand(chat, 'openFile', [{ name: 'fileId', value: fileId }]);
  }

  function afterOpenFile(chat, args) {
    if (args?.accepted !== true) { return; }
    chat.root.classList.add('chatbot-file-open');
    chat.root.querySelector('.chatbot-file-details-close')?.focus();
  }

  function closeFile(chat) {
    if (!chat.root.classList.contains('chatbot-file-open')) { return; }
    chat.root.classList.remove('chatbot-file-open');
    var card = fileOpeners[chat.root.id];
    delete fileOpeners[chat.root.id];
    if (card?.isConnected) { card.focus(); }
  }

  function enableFileDetails(chat) {
    if (chat.root.hasAttribute('data-file-details-enabled')) { return; }
    chat.root.setAttribute('data-file-details-enabled', 'true');
    chat.root.addEventListener('keydown', function(event) {
      if (event.key === 'Escape' && chat.root.classList.contains('chatbot-file-open')) {
        event.preventDefault();
        closeFile(chat);
      }
    });
  }

  /* message thread */

  /* every update of the thread brings the times back unformatted */
  function refreshThread(chat) {
    formatTimes(chat);
    scrollToBottom(chat);
  }

  /* the server renders each message time as a UTC instant; show it in the user's time zone */
  function formatTimes(chat) {
    chat.root.querySelectorAll('time.chatbot-time[datetime]').forEach(function(time) {
      var date = new Date(time.getAttribute('datetime'));
      if (isNaN(date.getTime())) { return; }
      time.textContent = TIME_FORMAT.format(date);
      time.title = FULL_TIME_FORMAT.format(date);
    });
  }

  function scrollToBottom(chat) {
    requestAnimationFrame(function() {
      chat.scroll.scrollTop = chat.scroll.scrollHeight;
    });
  }

  /* answer animation */

  function typeOutNewAnswer(chat) {
    var answer = findNewAnswer(chat);
    if (answer && !reducedMotion()) {
      typeOut(answer);
    }
  }

  /* only animate when the newest message is the answer that just arrived */
  function findNewAnswer(chat) {
    if (chat.root.querySelector('.chatbot-error')) { return null; }
    var messages = chat.root.querySelectorAll('.chatbot-message:not(.chatbot-thinking)');
    var last = messages[messages.length - 1];
    // typing out would replace the file cards
    var typeable = last?.classList.contains('chatbot-message-ai') && !last.querySelector('.chatbot-file-report');
    return typeable ? last : null;
  }

  function typeOut(message) {
    var $content = $(message).find('.chatbot-answer');
    var text = $content.text();
    var words = text.match(WORD_WITH_SPACES) || [];
    if (words.length === 0) { return; }

    var wordMs = Math.min(STREAM_WORD_MS, STREAM_MAX_MS / words.length);
    $content.css('min-height', $content.outerHeight()).addClass('chatbot-streaming').empty();

    var start = performance.now();
    var shown = 0;
    function step(now) {
      var due = Math.min(words.length, Math.floor((now - start) / wordMs) + 1);
      $content.append(words.slice(shown, due).map(function(word) {
        return $('<span class="chatbot-word">').text(word);
      }));
      shown = due;
      if (shown < words.length) {
        requestAnimationFrame(step);
      } else {
        setTimeout(finish, STREAM_FADE_MS);
      }
    }
    function finish() {
      $content.text(text).css('min-height', '').removeClass('chatbot-streaming');
    }
    requestAnimationFrame(step);
  }

  function copyAnswer(button) {
    var content = button.closest('.chatbot-message').querySelector('.chatbot-answer');
    var icon = button.querySelector('.ti');
    if (!navigator.clipboard) { return; }
    var text = content.getAttribute('data-copy-text') ?? content.textContent;
    navigator.clipboard.writeText(text).then(function() {
      icon.classList.replace('ti-copy', 'ti-check');
      setTimeout(function() { icon.classList.replace('ti-check', 'ti-copy'); }, COPIED_FEEDBACK_MS);
    }).catch(function() {});
  }

  return {
    afterAnswer: withChat(afterAnswer),
    afterOpenFile: withChat(afterOpenFile),
    afterReadFile: withChat(afterReadFile),
    afterRetry: withChat(afterRetry),
    afterSend: withChat(afterSend),
    afterUpload: withChat(afterUpload),
    closeFile: withChat(closeFile),
    copyAnswer: copyAnswer,
    handleInput: handleInput,
    handleKeyDown: handleKeyDown,
    init: withChat(init),
    openFile: function(clientId, fileId, card) {
      var chat = findParts(clientId);
      if (chat) { openFile(chat, fileId, card); }
    },
    pickFiles: withChat(pickFiles),
    readAllFiles: withChat(readAllFiles),
    readFile: withChat(readFile),
    removeFile: withChat(removeFile),
    requestFailed: withChat(requestFailed),
    toggleMoreFiles: toggleMoreFiles,
    retryRequest: withChat(retryRequest),
    uploadStarted: withChat(uploadStarted)
  };
}());

// components rendered before this script loaded queued their ids)
(window.AiChatbotPending || []).forEach(function(clientId) { AiChatbot.init(clientId); });
window.AiChatbotPending = [];
