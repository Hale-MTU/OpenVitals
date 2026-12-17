# Import A Medicine Register

OpenVitals offers medicine names as you type one in the medication editor. The names come from registers the app carries: the EMA's list for most of Europe, and the national registers of France, Finland, Sweden and Estonia. See [Medications](../features/medications.md).

Spain's register cannot be carried by the app: its agency allows a copy for your own use but not one that is passed on. You can download it yourself and give the file to OpenVitals. The app has no network access, so the download happens in your browser.

| Country | Agency | File | Where |
| --- | --- | --- | --- |
| Spain | Agencia Española de Medicamentos y Productos Sanitarios (AEMPS) | `prescripcion.zip`, about 16 MB | https://cima.aemps.es/cima/publico/nomenclator.html, the Nomenclátor de prescripción |

## Steps

1. Download the file on the phone, or copy it to the phone. Do not unzip it.
2. Open **Settings → Data import → Medicine names**. From the medication editor, **More medicine names** under the names offered opens the same screen.
3. Tap **Import a register file**.
4. Pick the file in the system's file picker. OpenVitals asks for no storage permission: it reads the one file you pick.
5. The button reads "Reading the file…" for a few seconds. The file is about 200 MB once unpacked and is read as a stream; nothing is unpacked to storage.
6. The register then shows in the card with its country and the day its data is of.

The next time you type a name in the medication editor, the register's medicines are offered with their form, strength and ATC code. They come before other countries' when the phone's country is Spain, and are found from any phone.

## What Is Kept

OpenVitals keeps a small file of its own with each medicine's name, active substances, form, strength, ATC code and a code of the register, under the app's private storage. The agency's file is not kept, and the file you downloaded is not changed or deleted.

Authorised medicines only are kept, each once, with the national code of its first pack. The name is as AEMPS writes it. The editor shows "Agencia Española de Medicamentos y Productos Sanitarios www.aemps.gob.es" and the date of the data under the names, as AEMPS asks.

**Remove** in the card deletes the app's copy. Importing a newer file replaces the older one. A register is as current as the day you downloaded it: download and import again to refresh it.

## If The File Is Refused

"That file is not the Spanish register (prescripcion.zip), or it could not be read" means the file was not that zip, or was cut short. Common causes:

- The zip was unpacked and one of its XML files was picked. Pick the zip.
- Another file of the same page was downloaded in place of the Nomenclátor de prescripción.
- The download did not finish.

Nothing of the file's contents is logged or reported.
