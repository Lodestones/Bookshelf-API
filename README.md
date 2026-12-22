# Bookshelf API

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

Bookshelf API allows you to hook into the Bookshelf Plugin to access quality of life managers that you can integrate into your plugin.<br>

The Bookshelf API also provides utility classes that you can use such as:
- [Creating Custom Menus](https://github.com/Lodestones/Bookshelf/tree/master/docs/menu_builder.md)
- [Utility Classes](https://github.com/Lodestones/Bookshelf/tree/master/src/main/java/to/lodestone/bookshelfapi/api/util)
  - [ArrayUtil](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/util/ArrayUtil.java)
  - [ByteUtil](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/util/ByteUtil.java)
  - [EnumUtil](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/util/EnumUtil.java)
  - [LocationUtil](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/util/LocationUtil.java)
  - [MiniMessageUtil](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/util/MiniMessageUtil.java)
    - Kyori Adventure Utility
    - Centering Messages
    - Converting MiniMessage to Components
    - Persisting Component Styles
  - [PackUtil](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/util/PackUtil.java)
  - [StringUtil](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/util/StringUtil.java)
  - [WorldUtil](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/util/WorldUtil.java)
- [Cooldown Manager](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/manager/ICooldownManager.java)
- Events
  - [Creating Events with BaseEvent](https://github.com/Lodestones/Bookshelf/blob/master/docs/creating_events.md)
  - [PlayerChatEvent](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/event/PlayerChatEvent.java)
- [Creating Custom Config Files](https://github.com/Lodestones/Bookshelf/blob/master/docs/creating_configs.md)
- [Task Schedulers](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/Task.java)
- [Fetching Players with Mojang API](https://github.com/Lodestones/Bookshelf/blob/master/src/main/java/to/lodestone/bookshelfapi/api/mojang/MojangProfile.java)

## Table of Contents
1. [Installing the Bookshelf API](#installation)
2. [What's in the Bookshelf API](#api)
3. [Using the Bookshelf API](#usage)
4. [Contributing to the Bookshelf API](#contributing)
5. [Bookshelf API's License](#license)
6. [Donating to help support the Bookshelf API](#donating)

---

## Donating
Bookshelf among other various plugins I have worked on are free to use!
Please consider donating to my ko-fi! It helps fund other projects that I am passionate about.

[![ko-fi](https://ko-fi.com/img/githubbutton_sm.svg)](https://ko-fi.com/E1E6RSLWV)

https://ko-fi.com/apollo30

---

# Installation
Below shows you how to install Bookshelf API into your project.
## Gradle
Add it in your root build.gradle at the end of repositories:
```java
    dependencyResolutionManagement {
        repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
        repositories {
		mavenCentral()
		maven { url 'https://jitpack.io' }
        }
    }
```
Add the dependency
```java
    dependencies {
        implementation 'com.github.Lodestones:Bookshelf:VERSION'
    }
```
## Maven
Add the JitPack repository to your build file
```xml
    <repositories>
        <repository>
            <id>jitpack.io</id>
            <url>https://jitpack.io</url>
        </repository>
    </repositories>
```
Add the dependency
```xml
    <dependency>
        <groupId>com.github.Lodestones</groupId>
        <artifactId>Bookshelf-API</artifactId>
        <version>VERSION</version>
    </dependency>
```

# Documentation

## Usage
Hooking into the Bookshelf API.

```java
import gg.lode.bookshelfapi.BookshelfAPI;
import gg.lode.bookshelfapi.IBookshelfAPI;

public class MainPlugin extends JavaPlugin {

  @Override
  public void onEnable() {

  }

  public IBookshelfAPI bookshelf() { // use this method to access the Bookshelf API.
    return BookshelfAPI.getApi(); // Retrieve the Bookshelf API instance.       
  }
}
```

---

## Saving big config files

`Configuration.markDirty()` copies the whole file on the main thread at the next `saveIfDirty()`. With an entry per player that adds up: about 17 ms for 20,000 players.

Pass the entry you changed and only that one is copied:

```java
players.set(uuid, section);
players.markDirty(uuid);   // saved by the next players.saveIfDirty()
```

Mark every entry you touch this way. Changes you don't mark aren't saved until the next full save.

# Contributing
See something Bookshelf doesn't support, a bug or something that may be useful? We welcome contributions to improve the Bookshelf API. Open an issue [here](https://github.com/Lodestones/Bookshelf/issues).

---

# License
Bookshelf is ARR. Please view the license [here](https://github.com/Lodestones/Bookshelf/blob/master/LICENSE).
