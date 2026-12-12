var AiChatbot = (function() {
  var STREAM_WORD_MS = 28;
  var STREAM_MAX_MS = 1200;
  var STREAM_FADE_MS = 300;
  var EXPAND_MS = 200;
  var COPIED_FEEDBACK_MS = 1500;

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
      newChat: root.querySelector('.chatbot-header-action'),
      scroll: root.querySelector('.chatbot-scroll'),
      clientNotices: root.querySelector('.chatbot-client-notices'),
      /* only present when the chatbot accepts uploads */
      uploadFailed: root.querySelector('.chatbot-upload-failed'),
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

  /* mixins, which call back to findParts and isBusy */
  var chatbot = Object.assign({ findParts: findParts, isBusy: isBusy }, AiChatbotFileDrop);

  /* called by Chatbot.xhtml on every render; safe to call repeatedly */
  function init(chat) {
    autoGrow(chat.input);
    updateSendButton(chat);
    refreshThread(chat);
    chatbot.enableFileDrop(chat);
    enableFileDetails(chat);
  }

  /* runs a p:remoteCommand of Chatbot.xhtml; a command that is not rendered does nothing */
  function runCommand(chat, name, params) {
    window[chat.root.getAttribute('data-commands') + '_' + name]?.(params);
  }

  /* request flow */

  function afterSend(chat, args) {
    // rejected as blank, or the request failed and args is undefined: keep the text in the input
    if (args?.accepted !== true) {
      refreshThread(chat);
      chat.input.focus();
      return;
    }
    clearInput(chat);
    popLatestUserMessage(chat);
    waitForAnswer(chat);
  }

  /* only the newest: every update renders the whole thread again */
  function popLatestUserMessage(chat) {
    var messages = chat.root.querySelectorAll('.chatbot-message-user');
    messages[messages.length - 1]?.classList.add('chatbot-message-pop');
  }

  function waitForAnswer(chat) {
    chat.requestError.hidden = true;
    setAnswering(chat, true);
    refreshThread(chat);
    runCommand(chat, 'getAnswer');
  }

  function afterAnswer(chat, args) {
    setAnswering(chat, false);
    autoGrow(chat.input);
    refreshThread(chat);
    if (args?.extracted === true) {
      runCommand(chat, 'showExtracted');
    }
    // "read all": read the next file
    if (args?.nextFilePending === true) {
      waitForAnswer(chat);
      return;
    }
    if (args?.readingFinished === true) {
      setReadingFiles(chat, false);
    }
    typeOutNewAnswer(chat);
    chat.input.focus();
  }

  function requestFailed(chat) {
    chat.requestError.hidden = false;
  }

  function retryRequest(chat) {
    // a failed send kept its text in the input, which enables Send; a failed answer left the input empty
    if (chat.send.disabled || chat.root.classList.contains('chatbot-reading-files')) {
      waitForAnswer(chat);
    } else {
      chat.send.click();
    }
  }

  function afterRetry(chat) {
    waitForAnswer(chat);
  }

  function reset(chat) {
    clearInput(chat);
    clearClientNotices(chat);
    setReadingFiles(chat, false);
    closeFile(chat);
    chat.root.classList.remove('chatbot-attachments-open');
    setAnswering(chat, false);
    chat.input.focus();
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
    // an <a> cannot be disabled; the class greys it out and isBusy() cancels its request
    chat.newChat?.setAttribute('aria-disabled', String(busy));
    chat.root.querySelectorAll('.chatbot-attach, .chatbot-attachments button:not(.chatbot-attachment-toggle), .chatbot-retry').forEach(function(button) {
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
    var heightBefore = box ? box.offsetHeight : 0;
    var changed = false;
    input.style.height = 'auto';
    if (box) {
      var expanded = input.value.length > 0 && (box.classList.contains('chatbot-box-expanded')
        || input.value.includes('\n') || input.scrollHeight > singleLineHeight(input));
      changed = box.classList.contains('chatbot-box-expanded') !== expanded;
      box.classList.toggle('chatbot-box-expanded', expanded);
      input.style.height = 'auto';
    }
    input.style.height = input.scrollHeight + 'px';
    if (changed) {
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

  /* file upload */

  function pickFiles(chat) {
    if (!isBusy(chat)) { chat.fileInput?.click(); }
  }

  function uploadStarted(chat) {
    clearClientNotices(chat);
    setUploading(chat, true);
  }

  function afterUpload(chat) {
    setUploading(chat, false);
    // the attached files took room from the thread
    scrollToBottom(chat);
  }

  function sendFile(chat, fileId) {
    runSendCommand(chat, 'sendFile', [{ name: 'fileId', value: fileId }]);
  }

  function sendAllFiles(chat) {
    if (isBusy(chat)) { return; }
    setReadingFiles(chat, true);
    runSendCommand(chat, 'sendAllFiles');
  }

  function setReadingFiles(chat, reading) {
    chat.root.classList.toggle('chatbot-reading-files', reading);
  }

  function reducedMotion() {
    return window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  }

  function runSendCommand(chat, command, params) {
    if (isBusy(chat)) { return; }
    clearClientNotices(chat);
    // busy from the click on, so that no second file is sent while this one is on its way
    chat.requestError.hidden = true;
    setAnswering(chat, true);
    runCommand(chat, command, params);
  }

  function afterSendFile(chat, args) {
    // not accepted: the file is no longer attached, or the request failed and args is undefined
    if (args?.accepted !== true) {
      setReadingFiles(chat, false);
      setAnswering(chat, false);
      refreshThread(chat);
      return;
    }
    popLatestUserMessage(chat);
    waitForAnswer(chat);
  }

  function removeFile(chat, fileId) {
    if (isBusy(chat)) { return; }
    clearClientNotices(chat);
    runCommand(chat, 'removeFile', [{ name: 'fileId', value: fileId }]);
  }

  /* an upload, or a request to send or remove a file, did not reach the server */
  function fileRequestFailed(chat) {
    chat.clientNotices.replaceChildren(chat.uploadFailed.content.cloneNode(true));
  }

  function clearClientNotices(chat) {
    chat.clientNotices.replaceChildren();
  }

  function toggleAttachments(button) {
    var open = button.closest('.chatbot').classList.toggle('chatbot-attachments-open');
    button.setAttribute('aria-expanded', String(open));
  }

  function toggleMoreFiles(button) {
    var open = button.closest('.chatbot-file-cards').classList.toggle('chatbot-file-cards-open');
    button.setAttribute('aria-expanded', String(open));
  }

  /* file details */

  /* per chatbot: the card to focus again on close */
  var fileOpeners = {};

  function openFile(chat, fileId, card) {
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
    var clientId = chat.root.id;
    chat.root.addEventListener('keydown', function(event) {
      if (event.key !== 'Escape') { return; }
      var current = findParts(clientId);
      if (current?.root.classList.contains('chatbot-file-open')) {
        event.preventDefault();
        closeFile(current);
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
    var content = message.querySelector('.chatbot-answer');
    var text = content.textContent;
    var words = text.match(/\S+\s*|\s+/g) || [];
    if (words.length === 0) { return; }

    var wordMs = Math.min(STREAM_WORD_MS, STREAM_MAX_MS / words.length);
    content.style.minHeight = content.offsetHeight + 'px';
    content.classList.add('chatbot-streaming');
    content.replaceChildren();

    var start = performance.now();
    var shown = 0;
    function step(now) {
      var due = Math.min(words.length, Math.floor((now - start) / wordMs) + 1);
      var batch = document.createDocumentFragment();
      for (; shown < due; shown++) {
        var word = document.createElement('span');
        word.className = 'chatbot-word';
        word.textContent = words[shown];
        batch.append(word);
      }
      content.append(batch);
      if (shown < words.length) {
        requestAnimationFrame(step);
      } else {
        setTimeout(finish, STREAM_FADE_MS);
      }
    }
    function finish() {
      if (!content.isConnected) { return; }
      content.textContent = text;
      content.style.minHeight = '';
      content.classList.remove('chatbot-streaming');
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
    closeFile: withChat(closeFile),
    openFile: function(clientId, fileId, card) {
      var chat = findParts(clientId);
      if (chat) { openFile(chat, fileId, card); }
    },
    afterRetry: withChat(afterRetry),
    afterSend: withChat(afterSend),
    afterSendFile: withChat(afterSendFile),
    afterUpload: withChat(afterUpload),
    copyAnswer: copyAnswer,
    fileRequestFailed: withChat(fileRequestFailed),
    handleInput: handleInput,
    handleKeyDown: handleKeyDown,
    init: withChat(init),
    isBusy: withChat(isBusy),
    pickFiles: withChat(pickFiles),
    removeFile: withChat(removeFile),
    requestFailed: withChat(requestFailed),
    toggleAttachments: toggleAttachments,
    toggleMoreFiles: toggleMoreFiles,
    reset: withChat(reset),
    retryRequest: withChat(retryRequest),
    sendAllFiles: withChat(sendAllFiles),
    sendFile: withChat(sendFile),
    uploadStarted: withChat(uploadStarted)
  };
}());

// components rendered before this script loaded queued their ids)
(window.AiChatbotPending || []).forEach(function(clientId) { AiChatbot.init(clientId); });
window.AiChatbotPending = [];
